package com.sep490.vsa.feature.faq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.security.AppUserPrincipal;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import static com.sep490.vsa.feature.faq.FaqDtos.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
        "spring.datasource.url=jdbc:mysql://localhost:3306/${faq.test.database:asvsj_faq_test_20261103}?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.places.osm.enabled=false", "app.moderation.retry-initial-delay-ms=3600000", "app.media.local-dir=target/faq-test-uploads"
})
@AutoConfigureMockMvc @ActiveProfiles("local") @Transactional
class FaqFlowTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired FaqService service;
    @Autowired ObjectMapper json;

    private MockHttpSession session(String role) {
        String tag=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO users(email,display_name,role,status,is_adult_confirmed) VALUES (?,?,?,'ACTIVE',TRUE)",tag+"@test.local",tag,role);
        long id=jdbc.queryForObject("SELECT id FROM users WHERE email=?",Long.class,tag+"@test.local");
        var auth=new UsernamePasswordAuthenticationToken(new AppUserPrincipal(id,tag+"@test.local",tag,role,"/moderator"),null,List.of(new SimpleGrantedAuthority("ROLE_"+role)));
        var session=new MockHttpSession();session.setAttribute("SPRING_SECURITY_CONTEXT",new SecurityContextImpl(auth));return session;
    }
    private AppUserPrincipal principal(MockHttpSession session) {return (AppUserPrincipal)((SecurityContextImpl)session.getAttribute("SPRING_SECURITY_CONTEXT")).getAuthentication().getPrincipal();}
    private MockHttpServletRequestBuilder csrf(MockHttpServletRequestBuilder request,MockHttpSession session) {return request.session(session).cookie(new Cookie("XSRF-TOKEN","token")).header("X-XSRF-TOKEN","token");}
    private Write request(String question,boolean published) {return new Write(question,"Helpful answer","LIVING",published,List.of(),null,null);}
    private long[] source(long author,String title) {
        jdbc.update("INSERT INTO blogs(author_id,blog_type,title,content,status) VALUES (?,'QA',?,'Question content','PUBLISHED')",author,title);
        long id=jdbc.queryForObject("SELECT id FROM blogs WHERE title=?",Long.class,title);
        jdbc.update("INSERT INTO comments(blog_id,author_id,content,status,like_count) VALUES (?,?,'Best answer','PUBLISHED',10)",id,author);
        long comment=jdbc.queryForObject("SELECT id FROM comments WHERE blog_id=?",Long.class,id);
        jdbc.update("UPDATE blogs SET best_comment_id=? WHERE id=?",comment,id);return new long[]{id,comment};
    }

    @Test void publicSearchTopicsPaginationAndHiddenEntries() throws Exception {
        var moderator=session("MODERATOR");String key=UUID.randomUUID().toString();
        var first=service.save(null,request("Alpha "+key,true),principal(moderator));
        service.save(null,request("Beta "+key,true),principal(moderator));
        var hidden=service.save(null,request("Hidden "+key,false),principal(moderator));
        mvc.perform(get("/api/faqs").param("q",key).param("size","1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.totalPages").value(2));
        mvc.perform(get("/api/faqs").param("q",key).param("topic","PROCEDURES"))
                .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/api/faqs/topics").param("q",key)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[1].count").value(2));
        mvc.perform(get("/api/faqs/"+hidden.id())).andExpect(status().isNotFound());
        mvc.perform(get("/api/faqs/"+first.id())).andExpect(jsonPath("$.data.answer").value("Helpful answer"));
        mvc.perform(get("/moderator/faqs").session(moderator)).andExpect(status().isOk());
    }

    /** A word no other entry holds: letters and digits only, so the search and the matcher see it as one word. */
    private static String word() {return "w"+UUID.randomUUID().toString().replace("-","").substring(0,12);}

    @Test void oldFaqAddressesOpenTheFaqTabOfHoiDap() throws Exception {
        mvc.perform(get("/faq")).andExpect(status().isMovedPermanently()).andExpect(header().string("Location","/qa?tab=faq"));
        mvc.perform(get("/faq/")).andExpect(status().isMovedPermanently()).andExpect(header().string("Location","/qa?tab=faq"));
        // The old page counted pages from 0, Hỏi-Đáp from 1
        mvc.perform(get("/faq?q=sim&topic=LIVING&page=1")).andExpect(status().isMovedPermanently())
                .andExpect(header().string("Location","/qa?tab=faq&q=sim&topic=LIVING&page=2"));
        mvc.perform(get("/pages/faq.html?id=3")).andExpect(status().isMovedPermanently())
                .andExpect(header().string("Location","/qa?tab=faq&id=3"));
        mvc.perform(get("/qa?tab=faq&id=3")).andExpect(status().isOk()).andExpect(forwardedUrl("/pages/qa.html"));
        // The Moderator pages and the API keep their addresses
        mvc.perform(get("/api/faqs")).andExpect(status().isOk());
        mvc.perform(get("/moderator/faqs")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/login"));
    }

    @Test void relatedEntriesAreFoundByTheirWordsBestFirstAndOnlyWhenPublished() throws Exception {
        var moderator=session("MODERATOR");String a=word(),b=word(),c=word();
        var best=service.save(null,new Write("Làm sao "+a+" "+b+" "+c+"?","Trả lời","LIVING",true,List.of(),null,null),principal(moderator));
        var weaker=service.save(null,new Write("Hỏi về "+a+" "+b,"Có nói "+c,"OTHER",true,List.of(new Resource("EXTERNAL",null,"https://www.moj.go.jp/","Cục xuất nhập cảnh")),null,null),principal(moderator));
        service.save(null,new Write(a+" "+b+" "+c+" ẩn","Trả lời","LIVING",false,List.of(),null,null),principal(moderator));
        mvc.perform(get("/api/faqs/related").param("q","Mình muốn hỏi "+a.toUpperCase()+" "+b+" "+c+" thế nào ạ?"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(best.id())).andExpect(jsonPath("$.data[1].id").value(weaker.id()))
                .andExpect(jsonPath("$.data[0].topicName").value("Sinh hoạt và đời sống"))
                .andExpect(jsonPath("$.data[1].answer").value("Có nói "+c))
                .andExpect(jsonPath("$.data[1].resources[0].label").value("Cục xuất nhập cảnh"));
        // The number asked for is kept within 1–5 (default 3)
        mvc.perform(get("/api/faqs/related").param("q",a+" "+b).param("limit","1")).andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(get("/api/faqs/related").param("q",a+" "+b).param("limit","0")).andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(get("/api/faqs/related").param("q",a+" "+b).param("limit","99")).andExpect(jsonPath("$.data.length()").value(2));
        // Question words alone, nothing, or too long a text
        mvc.perform(get("/api/faqs/related").param("q","Làm sao ạ?")).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/faqs/related")).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/faqs/related").param("q","x".repeat(201))).andExpect(status().isBadRequest());
        // An entry hidden later is no longer offered
        mvc.perform(csrf(put("/api/moderator/faqs/"+best.id()+"/visibility"),moderator).contentType(MediaType.APPLICATION_JSON).content("{\"published\":false}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/faqs/related").param("q",a+" "+b+" "+c)).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(weaker.id()));
    }

    @Test void searchIgnoresAccentsAndCaseAndTakesWildcardsLiterally() throws Exception {
        var moderator=session("MODERATOR");String key=word();
        var entry=service.save(null,new Write("Mở tài khoản ngân hàng "+key,"Mang thẻ cư trú "+key,"PROCEDURES",true,List.of(),null,null),principal(moderator));
        mvc.perform(get("/api/faqs").param("q","TAI KHOAN NGAN HANG "+key))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(entry.id()));
        mvc.perform(get("/api/faqs").param("q","the cu tru "+key.toUpperCase())).andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(get("/api/faqs/topics").param("q","tài khoản ngân hàng "+key))
                .andExpect(jsonPath("$.data[?(@.code=='PROCEDURES')].count").value(1))
                .andExpect(jsonPath("$.data[?(@.code=='LIVING')].count").value(0));
        mvc.perform(get("/api/moderator/faqs").session(moderator).param("q","mo tai khoan "+"ngan hang "+key))
                .andExpect(jsonPath("$.data.total").value(1));
        // % and _ are characters to find, not wildcards
        mvc.perform(get("/api/faqs").param("q","ngân_hàng "+key)).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/api/faqs").param("q","Mở%"+key)).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/api/faqs").param("q","\\"+key)).andExpect(jsonPath("$.data.total").value(0));
    }

    @Test void relatedReadsACopiedAnswerPastItsFirstKilobyteAndSuggestionsIgnoreAccents() {
        var moderator=session("MODERATOR");var me=principal(moderator);String key=UUID.randomUUID().toString().replace("-","");
        long[] source=source(me.id(),"Hỏi về đăng ký "+key);
        jdbc.update("UPDATE comments SET content=? WHERE id=?","Nói dài. ".repeat(200)+"Xem thêm zairyu"+key,source[1]);
        for(String q:List.of("dang ky "+key,"ĐĂNG  KÝ "+key,"zairyu"+key))
            assertThat(service.suggestions(q,false,0,20).items()).as(q).extracting(Suggestion::questionId).containsExactly(source[0]);
        var entry=service.save(null,new Write("Câu hỏi khác "+key,"","LIVING",true,List.of(),source[0],source[1]),me);
        assertThat(service.related("zairyu"+key,3)).extracting(Entry::id).containsExactly(entry.id());
    }

    @Test void moderatorCreatesEditsHidesAndRepublishesWhileOtherRolesAreBlocked() throws Exception {
        var moderator=session("MODERATOR");var member=session("USER");
        mvc.perform(get("/api/moderator/faqs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/moderator/faqs").session(member)).andExpect(status().isForbidden());
        mvc.perform(csrf(post("/api/moderator/faqs"),member).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request("Q",true))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/moderator/faqs").session(moderator).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request("Q",true))))
                .andExpect(status().isForbidden());
        var response=mvc.perform(csrf(post("/api/moderator/faqs"),moderator).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request("Original",true))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long id=json.readTree(response.getContentAsByteArray()).get("data").get("id").asLong();
        mvc.perform(csrf(put("/api/moderator/faqs/"+id),moderator).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request("Edited",true))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.question").value("Edited"));
        mvc.perform(csrf(put("/api/moderator/faqs/"+id+"/visibility"),moderator).contentType(MediaType.APPLICATION_JSON).content("{\"published\":false}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/faqs/"+id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/moderator/faqs/"+id).session(moderator)).andExpect(status().isOk());
        mvc.perform(csrf(put("/api/moderator/faqs/"+id+"/visibility"),moderator).contentType(MediaType.APPLICATION_JSON).content("{\"published\":true}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/faqs/"+id)).andExpect(status().isOk());
        // a topic code in another case finds its topic, as the old foreign key did, and answers the catalogue's code
        String key=word();
        var lower=mvc.perform(csrf(post("/api/moderator/faqs"),moderator).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new Write("Viết thường "+key,"Helpful answer","living",true,List.of(),null,null))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long lowerId=json.readTree(lower.getContentAsByteArray()).get("data").get("id").asLong();
        mvc.perform(get("/api/faqs/"+lowerId)).andExpect(jsonPath("$.data.topicCode").value("LIVING"));
        mvc.perform(get("/api/faqs").param("q",key).param("topic","living"))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value((int)lowerId));
        mvc.perform(csrf(post("/api/moderator/faqs"),moderator).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new Write("Không chủ đề "+key,"Helpful answer","NO_SUCH",true,List.of(),null,null))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Chủ đề không hợp lệ."));
    }

    @Test void bestAnswersBecomeSuggestionsAndCanCreateOrEnrichFaqExactlyOnce() throws Exception {
        var moderator=session("MODERATOR");var author=session("USER");String key=UUID.randomUUID().toString();
        long[] first=source(principal(author).id(),"Question one "+key),second=source(principal(author).id(),"Question two "+key);
        mvc.perform(get("/api/moderator/faqs/suggestions").session(moderator).param("q",key))
                .andExpect(jsonPath("$.data.total").value(2));
        var create=new Write("Curated FAQ","Reviewed answer","LIVING",true,List.of(new Resource("QUESTION",first[0],null,"Câu hỏi gốc")),first[0],first[1]);
        var response=mvc.perform(csrf(post("/api/moderator/faqs"),moderator).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(create)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long id=json.readTree(response.getContentAsByteArray()).get("data").get("id").asLong();
        mvc.perform(csrf(post("/api/moderator/faqs"),moderator).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(create)))
                .andExpect(status().isConflict());
        var enrich=new Write("Curated FAQ","Reviewed answer\nAdditional curated answer","LIVING",true,List.of(),second[0],second[1]);
        mvc.perform(csrf(put("/api/moderator/faqs/"+id),moderator).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(enrich)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/moderator/faqs/suggestions").session(moderator).param("q",key))
                .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/api/moderator/faqs/suggestions").session(moderator).param("q",key).param("processed","true"))
                .andExpect(jsonPath("$.data.total").value(2));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM faq_sources WHERE faq_id=?",Integer.class,id)).isEqualTo(2);
        var faq=service.detail(id,false);
        assertThat(faq.answer()).isEmpty();
        assertThat(faq.answers()).hasSize(2).allSatisfy(a->assertThat(a.content()).isEqualTo("Best answer"));
        assertThat(faq.answers()).extracting(Answer::questionId).containsExactly(first[0],second[0]);
        service.save(id,new Write("Edited","Moderator answer","LIVING",true,List.of(),null,null),principal(moderator));
        assertThat(service.detail(id,false).answers()).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT content FROM comments WHERE id=?",String.class,first[1])).isEqualTo("Best answer");
    }

    @Test void skippedSuggestionsDisappearAndRequireModeratorAndCsrf() throws Exception {
        var mod=session("MODERATOR");var member=session("USER");String key=UUID.randomUUID().toString();
        long[] source=source(principal(member).id(),key);
        byte[] body=json.writeValueAsBytes(new Source(source[0],source[1]));
        mvc.perform(csrf(post("/api/moderator/faqs/suggestions/skip"),member).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/moderator/faqs/suggestions/skip").session(mod).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(csrf(post("/api/moderator/faqs/suggestions/skip"),mod).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        mvc.perform(get("/api/moderator/faqs/suggestions").session(mod).param("q",key)).andExpect(jsonPath("$.data.total").value(0));
        assertThat(jdbc.queryForObject("SELECT content FROM comments WHERE id=?",String.class,source[1])).isEqualTo("Best answer");
    }

    @Test void theActivityLogSaysWhoWroteEditedHidAndSkippedAnEntry() throws Exception {
        var mod=session("MODERATOR");var member=session("USER");long me=principal(mod).id();String question="Nhật ký "+word()+"?";
        var first=new Write(question,"Câu trả lời bí mật","LIVING",true,List.of(),null,null);
        var created=mvc.perform(csrf(post("/api/moderator/faqs"),mod).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(first)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long id=json.readTree(created.getContentAsByteArray()).get("data").get("id").asLong();
        assertThat(logs(me)).singleElement().satisfies(row->{
            assertThat(row).containsEntry("action","FAQ_CREATED").containsEntry("actor_role","MODERATOR").containsEntry("target_type","FAQ")
                    .containsEntry("target_id",id).containsEntry("description","Thêm FAQ “"+question+"”");
            assertThat(json.readTree((String)row.get("new_value")).get("status").asText()).isEqualTo("PUBLISHED");
        });
        // The same form again and a refused one leave no row
        edit(id,first,mod).andExpect(status().isOk());
        edit(id,new Write(question,"Câu trả lời bí mật","NO_SUCH",true,List.of(),null,null),mod).andExpect(status().isBadRequest());
        assertThat(logs(me)).hasSize(1);
        String edited=question+" (mới)";
        edit(id,new Write(edited,"Câu trả lời khác","LIVING",true,List.of(new Resource("EXTERNAL",null,"https://example.org/a","Trang chính thức")),null,null),mod)
                .andExpect(status().isOk());
        assertThat(logs(me)).hasSize(2).last().satisfies(row->{
            assertThat(row).containsEntry("action","FAQ_UPDATED").containsEntry("target_id",id)
                    .containsEntry("description","Sửa FAQ “"+edited+"”: câu hỏi, câu trả lời, liên kết");
            assertThat(json.readTree((String)row.get("old_value")).get("question").asText()).isEqualTo(question);
            assertThat(json.readTree((String)row.get("new_value")).get("links").asInt()).isEqualTo(1);
        });
        // Hidden and shown again; pressing the same button twice is one change
        for(boolean published:new boolean[]{false,false,true,true})
            mvc.perform(csrf(put("/api/moderator/faqs/"+id+"/visibility"),mod).contentType(MediaType.APPLICATION_JSON).content("{\"published\":"+published+"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.published").value(published));
        mvc.perform(csrf(put("/api/moderator/faqs/"+Long.MAX_VALUE+"/visibility"),mod).contentType(MediaType.APPLICATION_JSON).content("{\"published\":true}"))
                .andExpect(status().isNotFound());
        assertThat(logs(me)).hasSize(4).extracting(row->row.get("action")).containsExactly("FAQ_CREATED","FAQ_UPDATED","FAQ_HIDDEN","FAQ_SHOWN");
        assertThat(logs(me).get(2)).containsEntry("description","Ẩn FAQ “"+edited+"”");
        assertThat(logs(me).get(3)).containsEntry("description","Hiện FAQ “"+edited+"”");

        // A community answer used in the entry, and a suggestion skipped (twice: one row)
        long[] used=source(principal(member).id(),"Dùng "+word()),skipped=source(principal(member).id(),"Bỏ qua "+word());
        edit(id,new Write(edited,"Câu trả lời khác","LIVING",true,List.of(new Resource("EXTERNAL",null,"https://example.org/a","Trang chính thức")),used[0],used[1]),mod)
                .andExpect(status().isOk());
        assertThat(logs(me)).hasSize(5).last().satisfies(row->assertThat((String)row.get("description")).endsWith("thêm câu trả lời từ cộng đồng"));
        for(int i=0;i<2;i++)
            mvc.perform(csrf(post("/api/moderator/faqs/suggestions/skip"),mod).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(new Source(skipped[0],skipped[1])))).andExpect(status().isOk());
        assertThat(logs(me)).hasSize(6).last().satisfies(row->{
            assertThat(row).containsEntry("action","FAQ_SUGGESTION_SKIPPED").containsEntry("target_type","QUESTION").containsEntry("target_id",skipped[0]);
            assertThat((String)row.get("description")).startsWith("Bỏ qua đề xuất FAQ từ câu hỏi “Bỏ qua ");
            assertThat(json.readTree((String)row.get("new_value")).get("answerId").asLong()).isEqualTo(skipped[1]);
        });
        // Questions only: the answers are not copied into the log
        assertThat(logs(me).toString()).doesNotContain("Câu trả lời bí mật","Câu trả lời khác","Best answer");
        assertThat(logs(principal(member).id())).isEmpty();
    }
    private List<java.util.Map<String,Object>> logs(long actor) {
        return jdbc.queryForList("SELECT action,actor_role,target_type,target_id,description,old_value,new_value FROM activity_logs WHERE actor_id=? ORDER BY id",actor);
    }
    private org.springframework.test.web.servlet.ResultActions edit(long id,Write request,MockHttpSession mod) throws Exception {
        return mvc.perform(csrf(put("/api/moderator/faqs/"+id),mod).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request)));
    }

    @Test void staleHiddenSourcesAndInvalidLinksCannotBePublished() throws Exception {
        var moderator=session("MODERATOR");long[] source=source(principal(moderator).id(),UUID.randomUUID().toString());
        jdbc.update("UPDATE comments SET status='HIDDEN' WHERE id=?",source[1]);
        mvc.perform(csrf(post("/api/moderator/faqs"),moderator).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(new Write("FAQ","Answer","LIVING",true,List.of(),source[0],source[1]))))
                .andExpect(status().isConflict());
        for(var resource:List.of(new Resource("EXTERNAL",null,"javascript:alert(1)","Bad"),new Resource("GUIDE",Long.MAX_VALUE,null,"Missing"))) {
            mvc.perform(csrf(post("/api/moderator/faqs"),moderator).contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(new Write("FAQ","Answer","LIVING",true,List.of(resource),null,null))))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(csrf(post("/api/moderator/faqs"),moderator).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request(" ",true)))).andExpect(status().isBadRequest());
    }

    @Test void publicFaqResourcesStopLinkingToContentThatIsNoLongerPublic() throws Exception {
        var moderator=session("MODERATOR");String title=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO guide_items(stage_code,title,published,created_by) VALUES ('PRE',?,TRUE,?)",title,principal(moderator).id());
        long guide=jdbc.queryForObject("SELECT id FROM guide_items WHERE title=?",Long.class,title);
        var faq=service.save(null,new Write("Guide FAQ","Answer","PREPARATION",true,List.of(new Resource("GUIDE",guide,null,"Cẩm nang")),null,null),principal(moderator));
        mvc.perform(get("/api/faqs/"+faq.id())).andExpect(jsonPath("$.data.resources.length()").value(1));
        jdbc.update("UPDATE guide_items SET published=FALSE WHERE id=?",guide);
        mvc.perform(get("/api/faqs/"+faq.id())).andExpect(jsonPath("$.data.resources.length()").value(0));
    }

    // ---------------------------------------------------------------- V38: faq_sources with a status, links as JSON

    /** The faq_sources rows of a suggestion: "status/faq_id/content/processed_by". */
    private List<String> sourceRows(long[] source) {
        return jdbc.queryForList("SELECT CONCAT_WS('/',status,COALESCE(faq_id,'-'),COALESCE(content,'-'),processed_by) FROM faq_sources WHERE question_id=? AND answer_id=?",
                String.class,source[0],source[1]);
    }

    @Test void skippingTwiceKeepsOneSkippedRowAndASkippedSuggestionCanStillBeUsed() throws Exception {
        var first=session("MODERATOR");var second=session("MODERATOR");var member=session("USER");String key=word();
        long[] used=source(principal(member).id(),"Used "+key),skipped=source(principal(member).id(),"Skipped "+key);
        long mod1=principal(first).id(),mod2=principal(second).id();
        service.skip(new Source(skipped[0],skipped[1]),principal(first));
        assertThat(sourceRows(skipped)).containsExactly("SKIPPED/-/-/"+mod1);
        // skipping again (another Moderator): one row, the last Moderator kept
        mvc.perform(csrf(post("/api/moderator/faqs/suggestions/skip"),second).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new Source(skipped[0],skipped[1])))).andExpect(status().isOk());
        assertThat(sourceRows(skipped)).containsExactly("SKIPPED/-/-/"+mod2);
        // a skipped suggestion is in neither list
        assertThat(service.suggestions(key,false,0,20).items()).extracting(Suggestion::questionId).containsExactly(used[0]);
        assertThat(service.suggestions(key,true,0,20).items()).isEmpty();

        // An entry from the first suggestion, then the skipped one added to it: its row becomes USED with the text
        var entry=service.save(null,new Write("FAQ "+key,"","LIVING",true,List.of(),used[0],used[1]),principal(first));
        jdbc.update("UPDATE comments SET content='Second best answer' WHERE id=?",skipped[1]);
        var enriched=service.save(entry.id(),new Write("FAQ "+key,"","LIVING",true,List.of(),skipped[0],skipped[1]),principal(second));
        assertThat(sourceRows(skipped)).containsExactly("USED/"+entry.id()+"/Second best answer/"+mod2);
        // the answer added last is listed last; answers[].id is the faq_sources id
        assertThat(enriched.answers()).extracting(Answer::content).containsExactly("Best answer","Second best answer");
        assertThat(enriched.answers()).extracting(Answer::id).containsExactlyElementsOf(jdbc.queryForList(
                "SELECT id FROM faq_sources WHERE faq_id=? AND status='USED' ORDER BY id",Long.class,entry.id()));
        assertThat(service.suggestions(key,true,0,20).items()).extracting(Suggestion::faqId).containsOnly(entry.id()).hasSize(2);
        // the search reads the copied answers too
        mvc.perform(get("/api/faqs").param("q","Second best answer").param("size","50"))
                .andExpect(jsonPath("$.data.items[?(@.id=="+entry.id()+")]").exists());

        // A used suggestion can be neither used again nor skipped
        assertThatThrownBy(()->service.save(null,new Write("Again "+key,"","LIVING",true,List.of(),skipped[0],skipped[1]),principal(first)))
                .hasMessage("Đề xuất này đã được xử lý.");
        assertThatThrownBy(()->service.skip(new Source(used[0],used[1]),principal(first))).hasMessage("Đề xuất đã được xử lý.");
        assertThat(sourceRows(used)).containsExactly("USED/"+entry.id()+"/Best answer/"+mod1);
    }

    @Test void linksAreKeptInOrderAndOnlyAnEditWithoutASourceReplacesThem() throws Exception {
        var moderator=session("MODERATOR");var member=session("USER");String key=word();
        jdbc.update("INSERT INTO guide_items(stage_code,title,published,created_by) VALUES ('PRE',?,TRUE,?)",key,principal(moderator).id());
        long guide=jdbc.queryForObject("SELECT id FROM guide_items WHERE title=?",Long.class,key);
        long[] question=source(principal(member).id(),"Linked "+key),extra=source(principal(member).id(),"Extra "+key);
        // what the page sends beside the kind is dropped as before: a url of a GUIDE, a target of an EXTERNAL link
        var links=List.of(new Resource("EXTERNAL",99L,"https://www.moj.go.jp/isa/","  Cục \"xuất\" nhập cảnh 日本 "),
                new Resource("GUIDE",guide,"https://ignored.example/","Cẩm nang"),new Resource("QUESTION",question[0],null,"Câu hỏi"));
        var entry=service.save(null,new Write("Links "+key,"Answer","LIVING",true,links,null,null),principal(moderator));
        assertThat(json.readTree(jdbc.queryForObject("SELECT resources FROM faq_entries WHERE id=?",String.class,entry.id())))
                .isEqualTo(json.readTree("[{\"kind\":\"EXTERNAL\",\"targetId\":null,\"url\":\"https://www.moj.go.jp/isa/\",\"label\":\"Cục \\\"xuất\\\" nhập cảnh 日本\"},"
                        +"{\"kind\":\"GUIDE\",\"targetId\":"+guide+",\"url\":null,\"label\":\"Cẩm nang\"},"
                        +"{\"kind\":\"QUESTION\",\"targetId\":"+question[0]+",\"url\":null,\"label\":\"Câu hỏi\"}]"));
        mvc.perform(get("/api/faqs/"+entry.id())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resources[*].kind").value(org.hamcrest.Matchers.contains("EXTERNAL","GUIDE","QUESTION")))
                .andExpect(jsonPath("$.data.resources[0].label").value("Cục \"xuất\" nhập cảnh 日本"))
                .andExpect(jsonPath("$.data.resources[0].targetId").doesNotExist())
                .andExpect(jsonPath("$.data.resources[1].targetId").value(guide))
                .andExpect(jsonPath("$.data.resources[1].url").doesNotExist());

        // An edit that adds a source keeps the links and appends the answer
        var kept=service.save(entry.id(),new Write("Links "+key,"Answer","LIVING",true,List.of(),extra[0],extra[1]),principal(moderator));
        assertThat(kept.resources()).extracting(Resource::kind).containsExactly("EXTERNAL","GUIDE","QUESTION");
        assertThat(kept.answers()).extracting(Answer::questionId).containsExactly(extra[0]);
        // An edit without a source replaces them (here: none left)
        var replaced=service.save(entry.id(),new Write("Links "+key,"Answer","LIVING",true,List.of(),null,null),principal(moderator));
        assertThat(replaced.resources()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT JSON_LENGTH(resources) FROM faq_entries WHERE id=?",Integer.class,entry.id())).isZero();
        assertThat(replaced.answers()).hasSize(1);
    }
}
