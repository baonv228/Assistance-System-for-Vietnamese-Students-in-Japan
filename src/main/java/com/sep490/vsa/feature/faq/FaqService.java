package com.sep490.vsa.feature.faq;
import com.sep490.vsa.common.db.OldTopicCodeMirror;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.blog.ActiveAuthors;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.net.URI;
import java.sql.*;
import java.util.*;
import static com.sep490.vsa.feature.faq.FaqDtos.*;

@Service @Transactional(readOnly=true)
public class FaqService {
 private final JdbcTemplate jdbc;
 private final ObjectMapper json;
 private final ActivityLogService activityLog;
 public FaqService(JdbcTemplate jdbc,ObjectMapper json,ActivityLogService activityLog){this.jdbc=jdbc;this.json=json;this.activityLog=activityLog;}
 /**
  * The columns {@link #map} reads, listed (it reads the links from f.resources, JSON): the topic is a FAQ_TOPIC row of
  * catalog_items found by f.topic_id, and its code is the catalogue's.
  */
 private static final String SELECT="SELECT f.id,f.question,f.answer,f.resources,f.published,f.created_at,f.updated_at,t.code AS topic_key,t.name AS topic_name FROM faq_entries f JOIN catalog_items t ON t.id=f.topic_id AND t.scope='FAQ_TOPIC' ";
 /** The id of a FAQ topic by its code (accents and case ignored, as the old foreign key compared). */
 static final String TOPIC_ID="SELECT id FROM catalog_items WHERE scope='FAQ_TOPIC' AND code=?";
 /**
  * The answers copied from community best answers: the USED faq_sources rows with content (rows from before V26 have
  * none, their text is in faq_entries.answer; SKIPPED rows have neither entry nor content), oldest first. MySQL cuts
  * the joined text at group_concat_max_len (1024 bytes unless set): only for a query that raises it, see {@link #related}.
  */
 private static final String ANSWERS_TEXT="(SELECT GROUP_CONCAT(fa.content ORDER BY fa.id SEPARATOR ' ') FROM faq_sources fa WHERE fa.faq_id=f.id AND fa.content IS NOT NULL)";
 /**
  * Question or answer holds the words as typed, accents and case ignored (as the Hỏi-Đáp search). Each copied answer is
  * read on its own, whole. Parameters: the text, then its LIKE pattern twice.
  */
 private static final String SEARCH=" AND (?='' OR CONCAT(f.question,' ',f.answer) COLLATE utf8mb4_0900_ai_ci LIKE ? OR EXISTS (SELECT 1 FROM faq_sources fa WHERE fa.faq_id=f.id AND fa.content COLLATE utf8mb4_0900_ai_ci LIKE ?)) ";
 /** "Câu hỏi thường gặp liên quan": at most this many entries, the answer read up to this length. */
 static final int RELATED_MAX=5,RELATED_ANSWER_CHARS=3000,RELATED_SCAN=1000;
 private String query(String q){String value=VietnameseText.searchText(q);if(value.length()>200)throw bad("Từ khóa tối đa 200 ký tự.");return value;}
 private static String like(String search){return "%"+search.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%";}
 private void paging(int page,int size){if(page<0||size<1||size>50)throw bad("Phân trang không hợp lệ.");}
 public List<Topic> topics(String q,boolean moderator){String search=query(q);return jdbc.query("""
 SELECT t.code,t.name,COUNT(f.id) FROM catalog_items t LEFT JOIN faq_entries f ON f.topic_id=t.id
 AND (?=TRUE OR f.published=TRUE)
 """+SEARCH+" WHERE t.scope='FAQ_TOPIC' GROUP BY t.id,t.code,t.name,t.sort_order ORDER BY t.sort_order,t.code",(r,n)->new Topic(r.getString(1),r.getString(2),r.getLong(3)),moderator,search,like(search),like(search));}
 public Page<Entry> list(String q,String topic,String status,int page,int size,boolean moderator){
  paging(page,size);String search=query(q),category=topic==null?"":topic.trim();
  if(!List.of("ALL","PUBLISHED","HIDDEN").contains(status))throw bad("Trạng thái không hợp lệ.");
  String where=" WHERE (?=TRUE OR f.published=TRUE) AND (?='ALL' OR f.published=?) AND (?='' OR f.topic_id=(SELECT id FROM catalog_items WHERE scope='FAQ_TOPIC' AND code=?)) "+SEARCH;
  Object[] args={moderator,status,"PUBLISHED".equals(status),category,category,search,like(search),like(search)};
  long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM faq_entries f "+where,Long.class,args));
  int pages=(int)Math.ceil((double)total/size),current=Math.min(page,Math.max(0,pages-1));
  var params=new ArrayList<>(Arrays.asList(args));params.add(size);params.add((long)current*size);
  var items=jdbc.query(SELECT+where+" ORDER BY f.updated_at DESC,f.id DESC LIMIT ? OFFSET ?",(r,n)->map(r,moderator),params.toArray());
  return new Page<>(items,total,current,size,pages);
 }
 /**
  * Published entries that look like the text (a question being typed, or a search of Hỏi-Đáp), best first, see
  * {@link FaqMatcher}. Words of the text need not form one phrase of the entry, unlike {@link #list}.
  */
 public List<Entry> related(String q,int limit){
  var matcher=new FaqMatcher(query(q));
  if(matcher.isEmpty())return List.of();
  // The hint lets the copied answers be joined up to RELATED_ANSWER_CHARS characters (4 bytes each at most)
  var candidates=jdbc.query("SELECT /*+ SET_VAR(group_concat_max_len="+4*RELATED_ANSWER_CHARS+") */ f.id,f.question,LEFT(CONCAT(f.answer,' ',COALESCE("+ANSWERS_TEXT+",'')),?) FROM faq_entries f WHERE f.published=TRUE ORDER BY f.updated_at DESC,f.id DESC LIMIT ?",
    (r,n)->new FaqMatcher.Candidate(r.getLong(1),r.getString(2),r.getString(3)),RELATED_ANSWER_CHARS,RELATED_SCAN);
  var ids=matcher.rank(candidates,Math.max(1,Math.min(RELATED_MAX,limit)));
  // An entry hidden meanwhile is left out instead of failing the whole answer
  return ids.stream().flatMap(id->jdbc.query(SELECT+" WHERE f.id=? AND f.published=TRUE",(r,n)->map(r,false),id).stream()).toList();
 }
 public Entry detail(long id,boolean moderator){return jdbc.query(SELECT+" WHERE f.id=? AND (?=TRUE OR f.published=TRUE)",(r,n)->map(r,moderator),id,moderator).stream().findFirst().orElseThrow(()->new ApiException(HttpStatus.NOT_FOUND,"FAQ không tồn tại hoặc đã bị ẩn."));}
 private Entry map(ResultSet r,boolean moderator)throws SQLException{
  long id=r.getLong("id");List<Resource> resources=readResources(r.getString("resources"));
  if(!moderator)resources=resources.stream().filter(this::available).toList();
  return new Entry(id,r.getString("question"),r.getString("answer"),r.getString("topic_key"),r.getString("topic_name"),r.getBoolean("published"),r.getTimestamp("created_at").toInstant(),r.getTimestamp("updated_at").toInstant(),resources,jdbc.query("SELECT id,content,question_id,answer_id FROM faq_sources WHERE faq_id=? AND status='USED' AND content IS NOT NULL ORDER BY id",(a,n)->new Answer(a.getLong("id"),a.getString("content"),a.getLong("question_id"),a.getLong("answer_id"),available(new Resource("QUESTION",a.getLong("question_id"),null,"Nguồn"))),id));
 }
 /** faq_entries.resources: the links in their order, [{kind, targetId, url, label}] (ck_faq_resources). */
 private List<Resource> readResources(String value){
  if(value==null)return List.of();
  try{return json.readValue(value,new TypeReference<List<Resource>>(){});}
  catch(JsonProcessingException e){throw new IllegalStateException("Unreadable faq_entries.resources",e);}
 }
 /** The links as stored: targetId only for GUIDE/BLOG/QUESTION, url only for EXTERNAL, label trimmed (as before). */
 private String resourcesJson(List<Resource> links){
  var list=new ArrayList<Map<String,Object>>();
  for(var link:links){boolean external="EXTERNAL".equals(link.kind());var item=new LinkedHashMap<String,Object>();item.put("kind",link.kind());item.put("targetId",external?null:link.targetId());item.put("url",external?link.url():null);item.put("label",link.label().trim());list.add(item);}
  try{return json.writeValueAsString(list);}
  catch(JsonProcessingException e){throw new IllegalStateException("Cannot write the FAQ links",e);}
 }
 private boolean available(Resource link){
  if("EXTERNAL".equals(link.kind()))return validUrl(link.url());
  if(link.targetId()==null)return false;
  String sql=switch(link.kind()){
   case "GUIDE"->"SELECT COUNT(*) FROM guide_items WHERE id=? AND published=TRUE AND deleted_at IS NULL";
   case "BLOG","QUESTION"->"SELECT COUNT(*) FROM blogs b WHERE b.id=? AND b.status='PUBLISHED' AND b.blog_type='"+("BLOG".equals(link.kind())?"POST":"QA")+"' AND "+ActiveAuthors.of("b");
   default->throw bad("Loại liên kết không hợp lệ.");};
  return Objects.requireNonNull(jdbc.queryForObject(sql,Integer.class,link.targetId()))>0;
 }
 private static boolean validUrl(String value){try{URI u=URI.create(value==null?"":value);return ("https".equalsIgnoreCase(u.getScheme())||"http".equalsIgnoreCase(u.getScheme()))&&u.getHost()!=null&&u.getUserInfo()==null;}catch(IllegalArgumentException e){return false;}}
 private void moderator(AppUserPrincipal me){if(me==null||!"MODERATOR".equals(me.role()))throw new ApiException(HttpStatus.FORBIDDEN,"Chỉ Moderator được quản lý FAQ.");}
 /** READ COMMITTED: the entry is read again after its row is locked, so the log compares with what is there now. */
 @Transactional(isolation=Isolation.READ_COMMITTED) public Entry save(Long id,Write request,AppUserPrincipal me){
  moderator(me);
  final long topicId=jdbc.query(TOPIC_ID,(r,n)->r.getLong(1),request.topicCode()).stream().findFirst().orElseThrow(()->bad("Chủ đề không hợp lệ."));
  var links=request.resources()==null?List.<Resource>of():request.resources();
  for(var resource:links)if(!available(resource))throw bad("Liên kết không hợp lệ hoặc nội dung không còn công khai.");
  if((request.sourceQuestionId()==null)!=(request.sourceAnswerId()==null))throw bad("Thiếu thông tin câu hỏi/câu trả lời nguồn.");
  String sourceContent=null;
  if(request.sourceQuestionId()!=null){
   var source=jdbc.query("SELECT c.content FROM blogs b JOIN comments c ON c.id=b.best_comment_id AND c.blog_id=b.id WHERE b.id=? AND c.id=? AND "+sourceVisible()+" FOR UPDATE",(r,n)->r.getString(1),request.sourceQuestionId(),request.sourceAnswerId());
   if(source.isEmpty())throw new ApiException(HttpStatus.CONFLICT,"Câu trả lời tiêu biểu đã thay đổi hoặc không còn công khai. Hãy tải lại đề xuất.");
   // a skipped suggestion may still be used (its SKIPPED row is replaced below)
   if(jdbc.queryForObject("SELECT COUNT(*) FROM faq_sources WHERE question_id=? AND answer_id=? AND status='USED'",Integer.class,request.sourceQuestionId(),request.sourceAnswerId())>0)throw new ApiException(HttpStatus.CONFLICT,"Đề xuất này đã được xử lý.");
   sourceContent=source.get(0);
  }
  final String baseAnswer=sourceContent==null?request.answer().trim():"";
  if(sourceContent==null&&request.answer().isBlank()&&(id==null||jdbc.queryForObject("SELECT COUNT(*) FROM faq_sources WHERE faq_id=? AND status='USED' AND content IS NOT NULL",Integer.class,id)==0))throw bad("Vui lòng nhập câu trả lời.");
  long entryId;Entry before=null;
  // The links (faq_entries.resources) are written with a new entry, and replaced by an edit without a source; an
  // edit that adds a source keeps them, as before
  final String linksJson=resourcesJson(links);
  if(id==null){var key=new GeneratedKeyHolder();jdbc.update(c->{var ps=c.prepareStatement("INSERT INTO faq_entries(question,answer,resources,topic_id,published,created_by,updated_by) VALUES (?,?,?,?,?,?,?)",Statement.RETURN_GENERATED_KEYS);ps.setString(1,request.question().trim());ps.setString(2,baseAnswer);ps.setString(3,linksJson);ps.setLong(4,topicId);ps.setBoolean(5,request.published());ps.setLong(6,me.id());ps.setLong(7,me.id());return ps;},key);entryId=Objects.requireNonNull(key.getKey()).longValue();}
  else{var found=jdbc.query("SELECT answer FROM faq_entries WHERE id=? FOR UPDATE",(r,n)->r.getString(1),id);if(found.isEmpty())throw new ApiException(HttpStatus.NOT_FOUND,"Không tìm thấy FAQ.");entryId=id;before=detail(id,true);
   if(sourceContent==null)jdbc.update("UPDATE faq_entries SET question=?,answer=?,resources=?,topic_id=?,published=?,updated_by=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",request.question().trim(),request.answer().trim(),linksJson,topicId,request.published(),me.id(),id);
   else jdbc.update("UPDATE faq_entries SET question=?,answer=?,topic_id=?,published=?,updated_by=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",request.question().trim(),found.get(0),topicId,request.published(),me.id(),id);}
  // until the K7 contract: the FAQ pages of the code of before find an entry by the old topic column (OldTopicCodeMirror)
  OldTopicCodeMirror.write(jdbc,OldTopicCodeMirror.Table.FAQ_ENTRIES,entryId);
  if(sourceContent!=null){
   // A skipped suggestion's row gives way to the USED one: a new row, so a new id and the new answer is listed last
   jdbc.update("DELETE FROM faq_sources WHERE question_id=? AND answer_id=? AND status='SKIPPED'",request.sourceQuestionId(),request.sourceAnswerId());
   jdbc.update("INSERT INTO faq_sources(question_id,answer_id,status,faq_id,content,processed_by) VALUES (?,?,'USED',?,?,?)",request.sourceQuestionId(),request.sourceAnswerId(),entryId,sourceContent,me.id());
  }
  var saved=detail(entryId,true);
  if(before==null)activityLog.recordLog(me.id(),"FAQ_CREATED","FAQ",entryId,null,logValues(saved),"Thêm FAQ “"+saved.question()+"”"+(saved.published()?"":" (đang ẩn)"));
  else{var changes=changes(before,saved);if(!changes.isEmpty())activityLog.recordLog(me.id(),"FAQ_UPDATED","FAQ",entryId,logValues(before),logValues(saved),"Sửa FAQ “"+saved.question()+"”: "+String.join(", ",changes));}
  return saved;
 }
 @Transactional(isolation=Isolation.READ_COMMITTED) public Entry visibility(long id,boolean published,AppUserPrincipal me){
  moderator(me);
  if(jdbc.query("SELECT id FROM faq_entries WHERE id=? FOR UPDATE",(r,n)->r.getLong(1),id).isEmpty())throw new ApiException(HttpStatus.NOT_FOUND,"Không tìm thấy FAQ.");
  var before=detail(id,true);
  jdbc.update("UPDATE faq_entries SET published=?,updated_by=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",published,me.id(),id);
  var saved=detail(id,true);
  if(before.published()!=published)activityLog.recordLog(me.id(),published?"FAQ_SHOWN":"FAQ_HIDDEN","FAQ",id,Map.of("status",status(before)),Map.of("status",status(saved)),(published?"Hiện FAQ “":"Ẩn FAQ “")+saved.question()+"”");
  return saved;
 }
 private static String status(Entry e){return e.published()?"PUBLISHED":"HIDDEN";}
 /** What the activity log keeps of an entry: how much it holds, never its answers. */
 private static Map<String,Object> logValues(Entry e){
  var values=new LinkedHashMap<String,Object>();
  values.put("question",e.question());values.put("topic",e.topicName());values.put("status",status(e));values.put("links",e.resources().size());values.put("communityAnswers",e.answers().size());
  return values;
 }
 /** The parts a save changed, in the order of the form; empty when it changed nothing (then the log gets no row). */
 private static List<String> changes(Entry before,Entry after){
  var parts=new ArrayList<String>();
  if(!before.question().equals(after.question()))parts.add("câu hỏi");
  if(!before.answer().equals(after.answer()))parts.add("câu trả lời");
  if(!Objects.equals(before.topicCode(),after.topicCode()))parts.add("chủ đề");
  if(!before.resources().equals(after.resources()))parts.add("liên kết");
  if(before.answers().size()!=after.answers().size())parts.add("thêm câu trả lời từ cộng đồng");
  if(before.published()!=after.published())parts.add(after.published()?"hiện":"ẩn");
  return parts;
 }
 private String sourceVisible(){return "b.blog_type='QA' AND b.status='PUBLISHED' AND c.status='PUBLISHED' AND c.parent_id IS NULL AND "+ActiveAuthors.of("b")+" AND "+ActiveAuthors.of("c");}
 public Page<Suggestion> suggestions(String q,boolean processed,int page,int size){
  paging(page,size);String search=query(q);
  String from=" FROM blogs b JOIN comments c ON c.id=b.best_comment_id AND c.blog_id=b.id LEFT JOIN faq_sources fs ON fs.question_id=b.id AND fs.answer_id=c.id WHERE "+sourceVisible()+" AND NOT (fs.status <=> 'SKIPPED') AND (?=(fs.faq_id IS NOT NULL)) AND (?='' OR CONCAT(b.title,' ',c.content) COLLATE utf8mb4_0900_ai_ci LIKE ?) ";
  long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*)"+from,Long.class,processed,search,like(search)));int pages=(int)Math.ceil((double)total/size),current=Math.min(page,Math.max(0,pages-1));
  var items=jdbc.query("SELECT b.id,c.id,b.title,c.content,c.like_count,c.updated_at,fs.faq_id"+from+" ORDER BY c.like_count DESC,c.updated_at DESC,c.id DESC LIMIT ? OFFSET ?",(r,n)->new Suggestion(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getInt(5),r.getTimestamp(6).toInstant(),r.getObject(7,Long.class)),processed,search,like(search),size,(long)current*size);
  return new Page<>(items,total,current,size,pages);
 }
 @Transactional(isolation=Isolation.READ_COMMITTED) public void skip(Source source,AppUserPrincipal me){
  moderator(me);
  var valid=jdbc.query("SELECT b.title FROM blogs b JOIN comments c ON c.id=b.best_comment_id AND c.blog_id=b.id WHERE b.id=? AND c.id=? AND "+sourceVisible()+" FOR UPDATE",(r,n)->r.getString(1),source.questionId(),source.answerId());
  if(valid.isEmpty())throw new ApiException(HttpStatus.CONFLICT,"Đề xuất đã thay đổi. Hãy tải lại.");
  if(jdbc.queryForObject("SELECT COUNT(*) FROM faq_sources WHERE question_id=? AND answer_id=? AND status='USED'",Integer.class,source.questionId(),source.answerId())>0)throw new ApiException(HttpStatus.CONFLICT,"Đề xuất đã được xử lý.");
  boolean skippedBefore=jdbc.queryForObject("SELECT COUNT(*) FROM faq_sources WHERE question_id=? AND answer_id=? AND status='SKIPPED'",Integer.class,source.questionId(),source.answerId())>0;
  // Skipping again keeps one SKIPPED row and records the last Moderator (never its time, as before); never turns a
  // USED row back
  jdbc.update("INSERT INTO faq_sources(question_id,answer_id,status,processed_by) VALUES (?,?,'SKIPPED',?) ON DUPLICATE KEY UPDATE processed_by=IF(status='SKIPPED',VALUES(processed_by),processed_by)",source.questionId(),source.answerId(),me.id());
  if(!skippedBefore)activityLog.recordLog(me.id(),"FAQ_SUGGESTION_SKIPPED","QUESTION",source.questionId(),null,Map.of("answerId",source.answerId()),"Bỏ qua đề xuất FAQ từ câu hỏi “"+valid.get(0)+"”");
 }
 private static ApiException bad(String message){return new ApiException(HttpStatus.BAD_REQUEST,message);}
}
