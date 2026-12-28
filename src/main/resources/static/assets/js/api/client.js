const API_BASE = "/api";

/** Error thrown for a failed API call. `status` is the HTTP status, `fields` the per-field messages. */
export class ApiError extends Error {
    constructor(message, status, fields = {}) {
        super(message);
        this.status = status;
        this.fields = fields;
    }
}

let csrf = null;

const OFFLINE = "Không kết nối được máy chủ. Hãy kiểm tra mạng rồi thử lại.";

/** fetch, with a lost connection (offline, server down) turned into an ApiError the pages show like any other. */
async function send(url, options) {
    try {
        return await fetch(url, options);
    } catch {
        throw new ApiError(OFFLINE, 0);
    }
}

/** Spring Security needs the CSRF token in a header for every POST/PUT/PATCH/DELETE. */
async function csrfHeader(force = false) {
    if (!csrf || force) {
        const response = await send(`${API_BASE}/auth/csrf`, { credentials: "same-origin" });
        const payload = await response.json().catch(() => null);
        if (!response.ok || !payload?.data?.headerName) {
            throw new ApiError("Có lỗi xảy ra, vui lòng thử lại.", response.status);
        }
        csrf = payload.data;
    }
    return { [csrf.headerName]: csrf.token };
}

/** @param options fetch options, plus `whole`: answer { data, message } instead of the data alone */
async function request(path, options = {}, retried = false) {
    const method = (options.method || "GET").toUpperCase();
    // FormData (file uploads): the browser sets multipart/form-data with its boundary itself
    const headers = options.body instanceof FormData
        ? { ...options.headers }
        : { "Content-Type": "application/json", ...options.headers };
    if (method !== "GET") {
        Object.assign(headers, await csrfHeader());
    }
    const response = await send(`${API_BASE}${path}`, { ...options, method, headers, credentials: "same-origin" });
    if (response.status === 204) {
        return null;
    }
    let payload = null;
    try {
        payload = await response.json();
    } catch {
        payload = null;
    }

    // The CSRF token changes after login (also in another tab): Spring Security then refuses the call before the
    // application runs it, with Spring's own error body ({ status, error, path }, no "success"). Fetch a fresh token
    // and send it once more. A 403 of the application itself (MSG18, reporting locked…) is an ApiResponse with
    // "success": it is final and never sent twice.
    if (response.status === 403 && method !== "GET" && !retried && payload?.success === undefined) {
        await csrfHeader(true);
        return request(path, options, true);
    }
    if (!response.ok || payload?.success === false) {
        const message = payload?.message
            || (response.status === 401 ? "Bạn chưa đăng nhập." : "Có lỗi xảy ra, vui lòng thử lại.");
        throw new ApiError(message, response.status, payload?.data || {});
    }
    return options.whole ? { data: payload?.data, message: payload?.message } : payload?.data;
}

/**
 * The account a form was opened with. Another account may sign in in another tab meanwhile: the server then answers 409
 * instead of saving under that name (PageAccountCheck).
 */
const openedBy = (userId) => (userId ? { "X-Page-Account": String(userId) } : {});

const post = (path, body) => request(path, { method: "POST", body: JSON.stringify(body ?? {}) });
/** Sending or editing a comment: { data: the refreshed post, message }; the message names the word when it is held. */
const sendComment = (path, method, body) => request(path, { method, body: JSON.stringify(body), whole: true });
/** PUT {stars} to give or change a rating, DELETE (stars null) to remove it. */
const rate = (path, stars) => stars == null ? request(path, { method: "DELETE" })
    : request(path, { method: "PUT", body: JSON.stringify({ stars }) });

export const apiClient = {
    faqs: (params = {}) => request(`/faqs?${toQuery(params)}`),
    faqTopics: (q = "") => request(`/faqs/topics?${toQuery({ q })}`),
    faq: (id) => request(`/faqs/${id}`),
    faqRelated: (q, limit = 3) => request(`/faqs/related?${toQuery({ q, limit })}`),
    moderatorFaqs: (params = {}) => request(`/moderator/faqs?${toQuery(params)}`),
    moderatorFaqTopics: () => request("/moderator/faqs/topics"),
    skipFaqSuggestion: body => post("/moderator/faqs/suggestions/skip", body),
    faqSuggestions: (params = {}) => request(`/moderator/faqs/suggestions?${toQuery(params)}`),
    moderatorFaq: (id) => request(`/moderator/faqs/${id}`),
    saveFaq: (id, body) => id ? request(`/moderator/faqs/${id}`, { method: "PUT", body: JSON.stringify(body) }) : post("/moderator/faqs", body),
    faqVisibility: (id, published) => request(`/moderator/faqs/${id}/visibility`, { method: "PUT", body: JSON.stringify({ published }) }),
    // UC-M09 "Chủ đề blog" (Moderator): modTopics → { topics, nameMax, topicsPerPost }; create / rename / visibility →
    // { id, name, active, changed }; delete → { id, name, posts, questions, members }; order takes every topic id but
    // "Khác", first to last (409 when the list changed meanwhile); other posts → { items, page, size, total }
    modTopics: () => request("/moderator/blog-topics"),
    modCreateTopic: (name) => post("/moderator/blog-topics", { name }),
    modRenameTopic: (id, name) => request(`/moderator/blog-topics/${id}`, { method: "PUT", body: JSON.stringify({ name }) }),
    modTopicVisibility: (id, active) => request(`/moderator/blog-topics/${id}/visibility`, { method: "PUT", body: JSON.stringify({ active }) }),
    modTopicOrder: (topicIds) => request("/moderator/blog-topics/order", { method: "PUT", body: JSON.stringify({ topicIds }) }),
    modDeleteTopic: (id) => request(`/moderator/blog-topics/${id}`, { method: "DELETE" }),
    modOtherTopicPosts: (page = 0) => request(`/moderator/blog-topics/other-posts?${toQuery({ page })}`),
    getGuides: (params = {}) => request(`/guides?${toQuery(params)}`),
    guideTopics: () => request("/guides/topics"),
    guideSubjects: () => request("/guides/subjects"),
    guidePreparation: (id) => request(`/guides/${id}/preparation`),
    checkGuideTask: (id, taskId, completed) => request(`/guides/${id}/preparation/${taskId}`, { method: "PUT", body: JSON.stringify({ completed }) }),
    // Guide page, the viewer's side: { signedIn, member, saved, progress: { checklist, tasksDone, tasksTotal, percent,
    // done, nextTask } }. saveGuide → { saved }; markGuideDone (guides without a checklist only) → progress
    guideViewer: (id) => request(`/guides/${id}/viewer`),
    saveGuide: (id, on) => request(`/guides/${id}/save`, { method: on ? "POST" : "DELETE" }),
    markGuideDone: (id, on) => request(`/guides/${id}/done`, { method: on ? "POST" : "DELETE" }),
    moderatorGuide: (id) => request(`/moderator/guides/${id}`),
    deleteGuide: (id) => request(`/moderator/guides/${id}`, { method: "DELETE" }),
    updateGuide: (id, body) => request(`/moderator/guides/${id}`, { method: "PUT", body }),
    browseGuides: (params = {}) => request(`/guides/browse?${toQuery(params)}`),
    moderatorGuides: (params = {}) => request(`/moderator/guides/browse?${toQuery(params)}`),
    guide: (id) => request(`/guides/${id}`),
    createGuide: (body) => request("/moderator/guides", { method: "POST", body }),
    getScholarships: () => request("/scholarships"),

    // Auth
    providers: () => request("/auth/providers"),
    me: () => request("/auth/me"),
    login: (body) => post("/auth/login", body),
    logout: () => post("/auth/logout"),
    sendRegisterCode: (email) => post("/auth/register/send-code", { email }),
    verifyRegisterCode: (email, code) => post("/auth/register/verify-code", { email, code }),
    completeRegistration: (body) => post("/auth/register/complete", body),
    pendingSocial: () => request("/auth/social/pending"),
    completeSocial: (body) => post("/auth/social/complete", body),
    // UC-U05 "Quên mật khẩu": forgotPassword answers the message to show (the same whether the email has an account);
    // checkPasswordLink { email } (masked) or 400 when the link is used or expired
    forgotPassword: (email) => post("/auth/password/forgot", { email }),
    checkPasswordLink: (token) => post("/auth/password/check", { token }),
    resetPassword: (token, password, confirmPassword) => post("/auth/password/reset", { token, password, confirmPassword }),
    // UC-U06 "Đổi mật khẩu" / "Tạo mật khẩu" ({ currentPassword, password, confirmPassword }): the message to show
    changePassword: (body) => request("/me/password", { method: "PUT", body: JSON.stringify(body) }),

    // Legal documents: "tos", "privacy", "community"
    legal: (type) => request(`/legal/${type}`),

    // Homepage and "Tôi"
    guestHome: () => request("/home"),
    memberHome: () => request("/me/home"),
    // "Dành cho bạn" (all of it): { scope, q, areaName, stage, interests, scopes: [{ code, count }], page, hasMore, items };
    // scope ALL, NEAR, STAGE or INTEREST (left out or not available: ALL); q keeps the posts holding that text
    forYou: ({ scope, page = 0, q } = {}) => request(`/me/for-you?${toQuery({ scope, page, q })}`),
    // "Tìm kiếm" (Home, /search): { q, tooShort, total, places, posts, questions, guides, events, phrases, faqs }, each
    // part { total, items } with its first 5 items
    search: (q) => request(`/search?${toQuery({ q })}`),
    // "Review mới": { scope, areaName, prefectureName, scopes: [{ code, count }], page, hasMore, items }; scope AREA,
    // PREFECTURE or ALL (left out: the first one holding reviews)
    homeReviews: ({ scope, page = 0 } = {}) => request(`/home/reviews?${toQuery({ scope, page })}`),
    profile: () => request("/me/profile"),
    updateProfile: (body) => request("/me/profile", { method: "PUT", body: JSON.stringify(body) }),
    // "Điều chỉnh" on the Home: { areaId, stage, topicIds } saved together or not at all; topicIds null keeps the topics
    saveFeedPreferences: (body) => request("/me/feed-preferences", { method: "PUT", body: JSON.stringify(body) }),
    // "Chủ đề quan tâm" (Members): { max, topics: [{ id, name, chosen, learnt }] }; save sends the whole choice
    interests: () => request("/me/interests"),
    saveInterests: (topicIds) => request("/me/interests", { method: "PUT", body: JSON.stringify({ topicIds }) }),
    deleteAccount: () => request("/me", { method: "DELETE" }),
    // "Đã lưu": { places, posts, questions, guides, phrases, counts }. Unsave with saveBlog / saveQuestion / saveGuide /
    // savePhrase(id, false).
    saved: () => request("/me/saved"),
    // Public profile (UC-U07). The lists answer { items, page, hasMore }
    publicProfile: (id) => request(`/users/${id}`),
    userReviews: (id, page = 0) => request(`/users/${id}/reviews?${toQuery({ page })}`),
    userPosts: (id, page = 0) => request(`/users/${id}/posts?${toQuery({ page })}`),
    userQuestions: (id, page = 0) => request(`/users/${id}/questions?${toQuery({ page })}`),
    // UC-U10 "Lịch sử điểm": { items: [{ delta, reasonLabel, title, link, createdAt }], page, size, total, points }
    pointHistory: (page = 0) => request(`/me/points?${toQuery({ page })}`),
    // "Cẩm nang của tôi" (Members): { stage, stages: [{ code, title, done, total, current }], inProgress: [{ id, title,
    // topicName, stageCode, stageTitle, tasksDone, tasksTotal, percent, nextTask, lastActivityAt }], recentlyDone:
    // [{ id, title, stageCode, stageTitle, doneAt }] }
    myGuideProgress: () => request("/me/guides/progress"),
    // UC-U09 "Xin tag định danh": { tags: [{ id, name, description, color, selfieOnly, proofTypes, owned }], pending,
    // keepDays, photoMaxMb }; submitTagRequest takes FormData: part "request" (JSON {tagId, proofTypeId, consent}) + "photo"
    tagCompose: () => request("/me/tag-requests/compose"),
    submitTagRequest: (formData) => request("/me/tag-requests", { method: "POST", body: formData }),
    // Living-area picker (V10). areaPicker → { prefectures: [{ code, nameJa, nameEn, lat, lng }], devLocation };
    // the others answer areas { id, prefectureCode, nameJa, nameEn, name, lat, lng }
    areaPicker: () => request("/areas"),
    areasIn: (prefectureCode) => request(`/areas/prefectures/${encodeURIComponent(prefectureCode)}`),
    searchAreas: (q) => request(`/areas/search?${toQuery({ q })}`),
    nearestArea: (lat, lng) => request(`/areas/nearest?${toQuery({ lat, lng })}`),
    area: (id) => request(`/areas/${encodeURIComponent(id)}`),

    // "Trợ lý Senpai" (Members, docs/assistant/assistant-design.md). overview → { aiEnabled, documentsEnabled, limits:
    // { questionsPerDay, questionsLeft, documentsPerDay, documentsLeft }, keepDays, suggestions, conversations: [{ id,
    // title, updatedAt }] }; askAssistant / readAssistantDocument → { conversationId, title, question, answer, limits };
    // readAssistantDocument takes FormData: part "request" (JSON { conversationId }) + 1–3 "photos"
    assistantOverview: () => request("/me/assistant/overview"),
    assistantConversations: (page = 0) => request(`/me/assistant/conversations?${toQuery({ page })}`),
    assistantConversation: (id) => request(`/me/assistant/conversations/${encodeURIComponent(id)}`),
    deleteAssistantConversation: (id) =>
        request(`/me/assistant/conversations/${encodeURIComponent(id)}`, { method: "DELETE" }),
    askAssistant: ({ conversationId = null, question }) => post("/me/assistant/ask", { conversationId, question }),
    assistantFeedback: (messageId, value) =>
        post(`/me/assistant/messages/${encodeURIComponent(messageId)}/feedback`, { value }),
    readAssistantDocument: (formData) => request("/me/assistant/documents", { method: "POST", body: formData }),
    // "Liên hệ khẩn cấp" (public) → { groups: [{ category, label, contacts: [{ id, name, phone, dial, description,
    // languages, hours, regionNote, sourceUrl, verifiedOn }] }], updatedAt }
    emergencyContacts: () => request("/emergency-contacts"),
    // "Kho tri thức Trợ lý" (Moderator, /moderator/knowledge). kbStatus → { documents, chunks, embeddedChunks,
    // embeddingModel, aiEmbeddings, lastSyncAt, lastError, syncing, aiAnswers, answerModel, types, previews };
    // kbDocuments({ type, status, q, page }) → { items, page, size, total }; kbDocument(id) → { document, body,
    // passages, limits }; kbTry({ question, generate }) → { hits, confident, mode, …, preview };
    // kbGaps({ kind, reviewed, page }) → { items, page, size, total, waiting }
    kbStatus: () => request("/moderator/knowledge/status"),
    kbDocuments: (params = {}) => request(`/moderator/knowledge/documents?${toQuery(params)}`),
    kbDocument: (id) => request(`/moderator/knowledge/documents/${encodeURIComponent(id)}`),
    kbSaveDocument: (id, body) => id
        ? request(`/moderator/knowledge/documents/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(body) })
        : post("/moderator/knowledge/documents", body),
    kbDocumentActive: (id, active) => request(`/moderator/knowledge/documents/${encodeURIComponent(id)}/status`,
        { method: "PUT", body: JSON.stringify({ active }) }),
    kbDeleteDocument: (id) => request(`/moderator/knowledge/documents/${encodeURIComponent(id)}`, { method: "DELETE" }),
    kbSync: () => post("/moderator/knowledge/sync"),
    kbTry: (question, generate) => post("/moderator/knowledge/try", { question, generate }),
    kbGaps: (params = {}) => request(`/moderator/knowledge/gaps?${toQuery(params)}`),
    kbReviewGap: (messageId, reviewed) =>
        post(`/moderator/knowledge/gaps/${encodeURIComponent(messageId)}/reviewed`, { reviewed }),

    // Notifications (bell panel + "Thông báo"). page → { items, hasMore, unread } (unreadOnly: tab "Chưa đọc");
    // summary → { unread, latestId, processing, fresh: notifications after `after`, newest first, unseen: unread
    // after `seen` = the number on the bell }; readNotification(id) / readNotifications(upToId) → { unread }
    notifications: (page = 0, unreadOnly = false) =>
        request(`/me/notifications?${toQuery({ page, unread: unreadOnly ? true : undefined })}`),
    notificationSummary: (after, seen) => request(`/me/notifications/summary?${toQuery({ after, seen })}`),
    readNotifications: (upToId) => post("/me/notifications/read", { upToId: upToId ?? null }),
    readNotification: (id) => post(`/me/notifications/${encodeURIComponent(id)}/read`),

    // "Tin nhắn" between Members. chats(box: INBOX | REQUESTS) → { items, hasMore, counts: { unread, requests } };
    // chat / chatWith → { id (null before the first message), peer, status: { state, canSend, notice: { code, text },
    // blockedByMe, peerReadUpTo }, messages (oldest first), hasOlder, reportReasons, limits }
    chats: (box = "INBOX", page = 0) => request(`/me/chats?${toQuery({ box, page })}`),
    chatCounts: () => request("/me/chats/counts"),
    chat: (id) => request(`/me/chats/${id}`),
    chatWith: (userId) => request(`/me/chats/with/${userId}`),
    // limit: 1–200 (default 30); the page asks for more at once when it searches the whole conversation
    chatOlder: (id, before, limit) => request(`/me/chats/${id}/messages?${toQuery({ before, limit })}`),
    // → { messages (after `after`), changed (edited, recalled or reacted since `changedSince`), status, serverTime }
    chatUpdates: (id, after, changedSince) => request(`/me/chats/${id}/updates?${toQuery({ after, changedSince })}`),
    chatMessage: (id, messageId) => request(`/me/chats/${id}/messages/${messageId}`),
    // message: a text (plain) or { content } | { encrypted: { ciphertext, iv, senderKeyId, recipientKeyId,
    // frankingTag }, fileIds, replyToId } → { conversationId, message, status }
    sendChat: (id, message) => post(`/me/chats/${id}/messages`, typeof message === "string" ? { content: message } : message),
    sendChatTo: (userId, content) => post(`/me/chats/with/${userId}/messages`, { content }),
    // body { content } | { encrypted } → the message as it is now
    editChatMessage: (id, messageId, body) =>
        request(`/me/chats/${id}/messages/${messageId}`, { method: "PUT", body: JSON.stringify(body) }),
    recallChatMessage: (id, messageId) => request(`/me/chats/${id}/messages/${messageId}`, { method: "DELETE" }),
    // emoji one of ChatService.REACTIONS, or null to take one's reaction back → the message as it is now
    reactChatMessage: (id, messageId, emoji) => (emoji
        ? request(`/me/chats/${id}/messages/${messageId}/reaction`, { method: "PUT", body: JSON.stringify({ emoji }) })
        : request(`/me/chats/${id}/messages/${messageId}/reaction`, { method: "DELETE" })),
    chatTyping: (id) => post(`/me/chats/${id}/typing`),
    // FormData: "kind" (IMAGE | VIDEO | AUDIO) + "file" (the encrypted bytes) → { fileId }
    uploadChatFile: (id, formData) => request(`/me/chats/${id}/files`, { method: "POST", body: formData }),
    // GET with fetch(url, { credentials: "same-origin" }): the encrypted bytes, for the two members only
    chatFileUrl: (id, fileId) => `${API_BASE}/me/chats/${id}/files/${fileId}`,
    // End-to-end encryption keys. chatMyKey → { key: { id, publicKey, wrappedPrivateKey, wrapSalt, wrapIv,
    // wrapIterations, createdAt } | null }; createChatKey(body with those fields but id/createdAt) → that key;
    // chatKey(keyId) → { id, userId, publicKey, revoked } (own keys and keys of people the member talks to)
    chatMyKey: () => request("/me/chats/keys/me"),
    createChatKey: (body) => post("/me/chats/keys", body),
    chatKey: (keyId) => request(`/me/chats/keys/${keyId}`),
    // New-message notifications: { emailEnabled, pushEnabled }; push key → { publicKey } (base64url VAPID key)
    chatNotifySettings: () => request("/me/chats/notify/settings"),
    updateChatNotifySettings: (body) => request("/me/chats/notify/settings", { method: "PUT", body: JSON.stringify(body) }),
    pushPublicKey: () => request("/me/chats/notify/push-key"),
    // subscription = PushSubscription.toJSON(): { endpoint, keys: { p256dh, auth } }
    savePushSubscription: (subscription) => post("/me/chats/notify/push-subscriptions", subscription),
    deletePushSubscription: (endpoint) =>
        request("/me/chats/notify/push-subscriptions", { method: "DELETE", body: JSON.stringify({ endpoint }) }),
    readChat: (id, upToId) => post(`/me/chats/${id}/read`, { upToId: upToId ?? null }),
    acceptChat: (id) => post(`/me/chats/${id}/accept`),
    declineChat: (id) => post(`/me/chats/${id}/decline`),
    clearChat: (id) => request(`/me/chats/${id}`, { method: "DELETE" }),
    // body { reasonId, note, block } (+ plaintext, frankingKey for an encrypted message, see chat-crypto.js)
    reportChatMessage: (messageId, body) => post(`/me/chats/messages/${messageId}/report`, body),
    chatBlocks: () => request("/me/chats/blocks"),
    blockMember: (userId, on) => request(`/me/chats/blocks/${userId}`, { method: on ? "POST" : "DELETE" }),

    // Blog Feed (UC-09), posts only. params: { q, topicIds: [..], sort, page, size }
    blogs: (params = {}) => request(`/blogs?${toQuery(params)}`),
    blogOverview: () => request("/blogs/overview"),

    // Post Detail (UC-10). Calls that change comments return the refreshed post (sending and editing: sendComment).
    blog: (id) => request(`/blogs/${id}`),
    likeBlog: (id, on) => request(`/blogs/${id}/like`, { method: on ? "POST" : "DELETE" }),
    saveBlog: (id, on) => request(`/blogs/${id}/save`, { method: on ? "POST" : "DELETE" }),
    deleteBlog: (id) => request(`/blogs/${id}`, { method: "DELETE" }),
    reportBlog: (id, body) => post(`/blogs/${id}/report`, body),
    commentBlog: (id, body) => sendComment(`/blogs/${id}/comments`, "POST", body),
    likeComment: (id, on) => request(`/comments/${id}/like`, { method: on ? "POST" : "DELETE" }),
    // "Đánh giá từ cộng đồng" of posts and of comments, answers and replies (questions are not rated): stars 1–5 gives
    // or changes the rating, null removes it; the answer is the new `rating`
    rateBlog: (id, stars) => rate(`/blogs/${id}/rating`, stars),
    rateComment: (id, stars) => rate(`/comments/${id}/rating`, stars),
    reportComment: (id, body) => post(`/comments/${id}/report`, body),
    deleteComment: (id) => request(`/comments/${id}`, { method: "DELETE" }),
    updateComment: (id, content) => sendComment(`/comments/${id}`, "PUT", { content }),

    // Write Post (UC-11). createBlog takes FormData: part "post" (JSON {title, content, topicIds, placeIds,
    // externalPlaceIds}) + "images" (≤ 5) + "video" (≤ 1). userId = the account the form was opened with.
    blogCompose: () => request("/blogs/compose"),
    // "Địa điểm liên quan" (Viết bài, Đặt câu hỏi): { items: [{ id | null, externalId, name, nameJa, category,
    // address, source }], external: ON|OFF|SHORT|UNAVAILABLE|BUSY, externalReason }. Signed-in users only.
    searchPlaces: (q) => request(`/places/search?${toQuery({ q })}`),
    createBlog: (formData, userId) => request("/blogs", { method: "POST", body: formData, headers: openedBy(userId) }),
    // Edit ("Sửa bài"): the post as it is now + compose options; updateBlog takes FormData like createBlog, the JSON
    // part also lists keepMediaIds (attached photos/video to keep, in order)
    blogEditData: (id) => request(`/blogs/${id}/edit`),
    updateBlog: (id, formData, userId) =>
        request(`/blogs/${id}`, { method: "PUT", body: formData, headers: openedBy(userId) }),
    scamWarnings: (placeId) => request(`/blogs/scam-warnings?${toQuery({ placeId })}`),

    // Map (UC-U14, UC-U15): { categories, places, center, signedIn }; search { categories, places, external }
    mapOverview: () => request("/map"),
    mapEvents: (days) => request(`/map/events?${toQuery({ days })}`),
    /** `view` = the box on screen `{south, west, north, east}`: places inside it, else all of Japan nearest first. */
    mapSearch: (q, view = {}) => request(`/map/search?${toQuery({ q, ...view })}`),
    // UC-U19 "Cắm ghim": createPin takes FormData (part "pin" JSON + "images") ; UC-U20 "Báo đã đóng cửa"
    pinCompose: () => request("/map/pins/compose"),
    pinDuplicates: (lat, lng, names) => request(`/map/pins/duplicates?${toQuery({ lat, lng, names: names.join("|") })}`),
    createPin: (formData) => request("/map/pins", { method: "POST", body: formData }),
    /** "Báo cáo địa điểm": { kind: CLOSED | WRONG_INFO, note } → { count, threshold, queued } */
    reportPlace: (id, body) => post(`/map/places/${id}/report`, body),
    mapNearby: (lat, lng) => request(`/map/nearby?${toQuery({ lat, lng })}`),
    mapPlace: (id) => request(`/map/places/${id}`),
    mapPlaceReviews: (id, page = 0) => request(`/map/places/${id}/reviews?${toQuery({ page })}`),
    mapPlacePhrases: (id) => request(`/map/places/${id}/phrases`),
    saveMapPlace: (id, on) => request(`/map/places/${id}/save`, { method: on ? "POST" : "DELETE" }),
    // Write / Edit / Delete Review (UC-U16..18). createReview / updateReview take FormData: part "review" (JSON
    // {placeId | externalPlaceId, rating, content} / {rating, content, keepMediaIds}) + "images" (≤ 5) + "video" (≤ 1)
    reviewCompose: (placeId) => request(`/reviews/compose?${toQuery({ placeId })}`),
    createReview: (formData) => request("/reviews", { method: "POST", body: formData }),
    reviewEditData: (id) => request(`/reviews/${id}/edit`),
    updateReview: (id, formData) => request(`/reviews/${id}`, { method: "PUT", body: formData }),
    deleteReview: (id) => request(`/reviews/${id}`, { method: "DELETE" }),
    likeReview: (id, on) => request(`/reviews/${id}/like`, { method: on ? "POST" : "DELETE" }),
    reportReview: (id, body) => post(`/reviews/${id}/report`, body),

    // Hỏi-Đáp. params: { q, topicIds: [..], status: ALL|UNANSWERED|UNSOLVED|SOLVED, sort: NEWEST|LIKES|ANSWERS, page, size }
    questions: (params = {}) => request(`/questions?${toQuery(params)}`),
    questionOverview: () => request("/questions/overview"),
    questionCompose: () => request("/questions/compose"),
    // FormData: part "question" (JSON) + "images" (≤ 5) + "video" (≤ 1)
    askQuestion: (formData, userId) =>
        request("/questions", { method: "POST", body: formData, headers: openedBy(userId) }),
    questionEditData: (id) => request(`/questions/${id}/edit`),
    updateQuestion: (id, formData, userId) =>
        request(`/questions/${id}`, { method: "PUT", body: formData, headers: openedBy(userId) }),
    question: (id) => request(`/questions/${id}`),
    likeQuestion: (id, on) => request(`/questions/${id}/like`, { method: on ? "POST" : "DELETE" }),
    saveQuestion: (id, on) => request(`/questions/${id}/save`, { method: on ? "POST" : "DELETE" }),
    deleteQuestion: (id) => request(`/questions/${id}`, { method: "DELETE" }),
    reportQuestion: (id, body) => post(`/questions/${id}/report`, body),
    answerQuestion: (id, body) => sendComment(`/questions/${id}/answers`, "POST", body),
    chooseBestAnswer: (id, answerId) =>
        request(`/questions/${id}/best-answer`, { method: "PUT", body: JSON.stringify({ answerId }) }),

    // "Nhật ngữ". overview: { parts: [{ kind, name, icon, count, learned, topics, categories }], member, reportReasons,
    // savedCount }; phrases params: { topic, category, mine: learning|learned|saved, q } → [PhraseCard]; marks answer
    // { learning, learned }; flash: learned true ("Đã thuộc") / false ("Chưa thuộc"); savePhrase → { saved }
    phraseOverview: () => request("/phrases/overview"),
    phrases: (params = {}) => request(`/phrases?${toQuery(params)}`),
    phraseFlash: (id, learned) => post(`/phrases/${id}/flash`, { learned }),
    phraseClearFlash: (id) => request(`/phrases/${id}/flash`, { method: "DELETE" }),
    savePhrase: (id, on) => request(`/phrases/${id}/save`, { method: on ? "POST" : "DELETE" }),
    reportPhrase: (id, body) => post(`/phrases/${id}/report`, body),
    // "Nhiệm vụ hằng ngày" (Members): what the server cannot see by itself, e.g. { type: "LISTEN", phraseId } when
    // "Nghe" is pressed on "Câu tiếng Nhật hôm nay" → QuestChange { changed, justCompleted: [{ id, code, title, coins,
    // points }], bonusJustCompleted, bonusPoints, pointsAwarded, streak, streakMilestone, questPoints, … } (the xu keys
    // coins, bonusCoins, coinsAwarded, coinsToday, dailyCap and wallet stay at 0 for the mobile app since block K2)
    questEvent: (body) => post("/me/quests/events", body),

    // "Sổ làm thêm" (Members, /work; API contract: docs/contribution/so-lam-them-hop-dong-trien-khai.md §7). Times are
    // Japan local "yyyy-MM-ddTHH:mm", dates "yyyy-MM-dd". A write that makes a limit go over answers 409 with data
    // { code: "WMSG-05", warnings, confirmToken } and is saved once the same body comes back with that confirmToken.
    // workOverview → { today, date, weekStart, weekEnd, hasPlaces, status, current, currentVacation, days, weekTotals,
    // monthTotals, byPlace, pending, pendingCount, warnings, rules, warnMinutes, disclaimer }
    workOverview: (date) => request(`/me/work/overview?${toQuery({ date })}`),
    workRules: () => request("/me/work/rules"),
    // archived: "false" | "true" | "all" → { places, categories: [{ code, label, prohibited }], colors, limits }
    workPlaces: (archived = "all") => request(`/me/work/places?${toQuery({ archived })}`),
    // body { name, prefectureCode, category, colorIndex, startedOn, endedOn, confirmToken } → { place, warnings (, changed) }
    workSavePlace: (id, body) => (id
        ? request(`/me/work/places/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(body) })
        : post("/me/work/places", body)),
    workArchivePlace: (id, archived) =>
        request(`/me/work/places/${encodeURIComponent(id)}/archived`, { method: "PUT", body: JSON.stringify({ archived }) }),
    // without confirm: 409 { code: "WMSG-10", shiftCount } while the place has shifts → { deletedShifts }
    workDeletePlace: (id, confirm = false) =>
        request(`/me/work/places/${encodeURIComponent(id)}?${toQuery({ confirm: confirm ? "true" : undefined })}`,
            { method: "DELETE" }),
    workShifts: (from, to) => request(`/me/work/shifts?${toQuery({ from, to })}`),
    // body { workPlaceId, start, end, breakMinutes, note, completed (new only), confirmToken } → { shift, warnings (, changed) }
    workSaveShift: (id, body) => (id
        ? request(`/me/work/shifts/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(body) })
        : post("/me/work/shifts", body)),
    // "Đúng như lịch" = no time fields (the planned ones are taken); "Sửa giờ" = { start, end, breakMinutes, note }
    workConfirmShift: (id, body = {}) => post(`/me/work/shifts/${encodeURIComponent(id)}/confirm`, body),
    workCancelShift: (id) => post(`/me/work/shifts/${encodeURIComponent(id)}/cancel`),
    workDeleteShift: (id) => request(`/me/work/shifts/${encodeURIComponent(id)}`, { method: "DELETE" }),
    // simulation, writes nothing: { workPlaceId, start, end, breakMinutes, shiftId } → { minutes, crossesMidnight,
    // blocking, before, after, warnings, needsConfirmation, maxAdditionalMinutes, maxAdditionalDate, disclaimer }
    workCheckShift: (body) => post("/me/work/shifts/check", body),
    // { weekStart (a Monday), mode: "PREVIEW" | "APPLY", sourceShiftIds, previewToken, confirmToken }; APPLY answers
    // 409 { code: "WMSG-08" } when the schedule changed since the preview
    workCopyWeek: (body) => post("/me/work/shifts/copy-week", body),
    workVacations: () => request("/me/work/vacations"),
    // body { name, startDate, endDate, note, confirmToken } → { vacation, warnings (, changed) }
    workSaveVacation: (id, body) => (id
        ? request(`/me/work/vacations/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(body) })
        : post("/me/work/vacations", body)),
    workDeleteVacation: (id, confirmToken) =>
        request(`/me/work/vacations/${encodeURIComponent(id)}?${toQuery({ confirmToken })}`, { method: "DELETE" }),
    // { from, to, by: "WEEK" | "MONTH" } (left out: the last 12 weeks) → { from, to, by, buckets, byPlace, totals, limitMinutes }
    workStatistics: ({ from, to, by } = {}) => request(`/me/work/statistics?${toQuery({ from, to, by })}`),
    // The CSV is downloaded through a plain link: lib/work-view.js exportHref builds /api/me/work/export?…
    // Phase 2/3 (contract docs/contribution/so-lam-them-hop-dong-phase-2-3.md §6). Money = whole yen, always an
    // estimate. A place's wage versions: → { wages (oldest first), limits, lawNightPremiumPct, minWage, notices }
    workWages: (placeId) => request(`/me/work/places/${encodeURIComponent(placeId)}/wages`),
    // body { effectiveFrom (null = "từ đầu"), hourlyWageYen, nightPremiumPct, transportYenPerDay } → { wage, notices
    // (, changed) }; a second version from the same date answers 409 { code: "WMSG-13", wageId }
    workSaveWage: (placeId, wageId, body) => (wageId
        ? request(`/me/work/places/${encodeURIComponent(placeId)}/wages/${encodeURIComponent(wageId)}`,
            { method: "PUT", body: JSON.stringify(body) })
        : post(`/me/work/places/${encodeURIComponent(placeId)}/wages`, body)),
    workDeleteWage: (placeId, wageId) =>
        request(`/me/work/places/${encodeURIComponent(placeId)}/wages/${encodeURIComponent(wageId)}`, { method: "DELETE" }),
    // → { year, today, months[12], byPlace, totals, thresholds, notices, rules, disclaimer, incomeDisclaimer }
    workIncome: (year) => request(`/me/work/income?${toQuery({ year })}`),
    // → { year, records: [{ id, workPlaceId, placeName, month, grossYen, transportYen, netYen, note, estimate,
    // differenceYen }], limits }
    workPayRecords: (year) => request(`/me/work/pay-records?${toQuery({ year })}`),
    // body { workPlaceId, month: "yyyy-MM", grossYen, transportYen, netYen, note } → { record (, changed) }; a second
    // record of a month and place answers 409 { code: "WMSG-16", recordId }. Optional `deductions` (payslip deductions):
    // no key keeps the stored ones, null clears them
    workSavePayRecord: (id, body) => (id
        ? request(`/me/work/pay-records/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(body) })
        : post("/me/work/pay-records", body)),
    workDeletePayRecord: (id) => request(`/me/work/pay-records/${encodeURIComponent(id)}`, { method: "DELETE" }),
    // Estimated payslips after tax (contract docs/contribution/so-lam-them-hop-dong-luong-sau-thue.md §6): → { year,
    // today, months[12] { payMonth, taxYear, dataset, slips, summary }, separatelyPaid, notes, memberSettingsSaved,
    // labels, disclaimer, payrollDisclaimer }; 503 WMSG-11 on a database without V45
    workPayroll: (year) => request(`/me/work/payroll?${toQuery({ year })}`),
    // "Thuế và khấu trừ" of a workplace → { placeId, placeName, archived, settings, sharedBy, sourceOptions, otherKouSources,
    // activeKouSources }; the PUT body's soleKou: true moves the other active places from 甲 to 乙
    workPlacePayroll: (id) => request(`/me/work/places/${encodeURIComponent(id)}/payroll`),
    // body = the whole settings object (items always { mode, monthlyYen }) → the same shape + changed
    workSavePlacePayroll: (id, body) =>
        request(`/me/work/places/${encodeURIComponent(id)}/payroll`, { method: "PUT", body: JSON.stringify(body) }),
    // "Thông tin thuế chung" → { settings: { residency, residentTax, nationalHealthInsurance, nationalPension }, saved }
    workTaxSettings: () => request("/me/work/tax-settings"),
    workSaveTaxSettings: (body) => request("/me/work/tax-settings", { method: "PUT", body: JSON.stringify(body) }),
    // the member Home's card → { hasPlaces, today, status, current, pendingCount, nextShift, disclaimer }
    workSummary: () => request("/me/work/summary"),
    // → { alertsEnabled }; body { alertsEnabled }
    workSettings: () => request("/me/work/settings"),
    workSaveSettings: (body) => request("/me/work/settings", { method: "PUT", body: JSON.stringify(body) }),

    // Academic Manager. phrase body: { categoryId, kind: PHRASE|VOCAB, japanese, romaji, meaningVi, topicIds,
    // confirmDuplicate, reportCaseId } → { saved, duplicate, message }; topic body: { name, icon }
    acadOverview: () => request("/academic/overview"),
    acadOptions: () => request("/academic/options"),
    acadTopics: () => request("/academic/topics"),
    acadCreateTopic: (body) => post("/academic/topics", body),
    acadUpdateTopic: (id, body) => request(`/academic/topics/${encodeURIComponent(id)}`, { method: "PUT", body: JSON.stringify(body) }),
    acadDeleteTopic: (id) => request(`/academic/topics/${encodeURIComponent(id)}`, { method: "DELETE" }),
    // params: { category, topic, kind, q, page } → { items, page, size, total }
    acadPhrases: (params = {}) => request(`/academic/phrases?${toQuery(params)}`),
    acadPhrase: (id) => request(`/academic/phrases/${id}`),
    acadCreatePhrase: (body) => post("/academic/phrases", body),
    acadUpdatePhrase: (id, body) => request(`/academic/phrases/${id}`, { method: "PUT", body: JSON.stringify(body) }),
    acadDeletePhrase: (id) => request(`/academic/phrases/${id}`, { method: "DELETE" }),
    // open reports on phrases → [{ caseId, priority, reportCount, createdAt, reasons, reporters, phrase }]
    acadReports: () => request("/academic/reports"),
    acadDismissReport: (caseId) => post(`/academic/reports/${caseId}/dismiss`),

    // Lễ hội và sự kiện. events: [EventCard] soonest first; event: { event, tip, album, albumCount, reviews, viewer,
    // reportReasons }
    events: (q) => request(`/events?${toQuery({ q })}`),
    // eventPage: { tab (UPCOMING | PAST), q, tabs [{code, count}], items [EventCard], page (0-based), size, totalItems, totalPages }
    eventPage: ({ q, tab, page } = {}) => request(`/events/page?${toQuery({ q, tab, page })}`),
    eventPins: (days) => request(`/events/pins?${toQuery({ days })}`),
    event: (id) => request(`/events/${id}`),
    // "Viết review": { event, limits, quota, canPostLinks, review (own review of this year, to edit) }
    eventReviewForm: (id) => request(`/events/${id}/review-form`),
    // FormData: part "review" (JSON {rating, content}) + "images" (≤ 5) + "video" (≤ 1)
    createEventReview: (id, formData) => request(`/events/${id}/reviews`, { method: "POST", body: formData }),
    // FormData: part "review" (JSON {rating, content, keepMediaIds}) + new files
    updateEventReview: (reviewId, formData) => request(`/event-reviews/${reviewId}`, { method: "PUT", body: formData }),
    deleteEventReview: (reviewId) => request(`/event-reviews/${reviewId}`, { method: "DELETE" }),
    likeEventReview: (reviewId, on) => request(`/event-reviews/${reviewId}/like`, { method: on ? "POST" : "DELETE" }),
    reportEventReview: (reviewId, body) => post(`/event-reviews/${reviewId}/report`, body),

    // Moderator: UC-M07. create/update take FormData: part "event" (JSON) + optional "cover" photo
    modEvents: () => request("/moderator/events"),
    modCreateEvent: (formData) => request("/moderator/events", { method: "POST", body: formData }),
    modUpdateEvent: (id, formData) => request(`/moderator/events/${id}`, { method: "PUT", body: formData }),
    modDeleteEvent: (id) => request(`/moderator/events/${id}`, { method: "DELETE" }),
    modEventPlaces: (q) => request(`/moderator/events/places?${toQuery({ q })}`),

    // Moderator places. "Ghim mới" (UC-M05, UC-M06): { items, categories }, a pin's details, then approve
    // ({nameVi, categoryId}), reject ({reasonId}) or merge ({targetId}). "Báo đóng cửa": { waiting, closed, threshold }
    modPins: (params = {}) => request(`/moderator/pins?${toQuery(params)}`),
    modPin: (id) => request(`/moderator/pins/${id}`),
    modApprovePin: (id, body) => post(`/moderator/pins/${id}/approve`, body),
    modRejectPin: (id, reasonId) => post(`/moderator/pins/${id}/reject`, { reasonId }),
    modMergePin: (id, targetId) => post(`/moderator/pins/${id}/merge`, { targetId }),
    modClosed: () => request("/moderator/closed"),
    modSetClosed: (id, closed) => request(`/moderator/places/${id}/closed`, { method: "PUT", body: JSON.stringify({ closed }) }),
    modKeepOpen: (id) => request(`/moderator/places/${id}/closed-reports`, { method: "DELETE" }),
    modResolveWrongInfo: (id) => post(`/moderator/places/${id}/wrong-reports/resolve`),
    modDismissWrongInfo: (id) => request(`/moderator/places/${id}/wrong-reports`, { method: "DELETE" }),
    // "Địa điểm" (UC-M07, UC-M08). params: { q, category, source, status, area, page }. createPlace / updatePlace take
    // { osmId?, nameVi, nameJa, nameEn, address, categoryId, areaId, lat, lng, confirmDuplicate } and answer
    // { message, placeId, duplicates } (duplicates and no placeId = not saved, "Có thể trùng")
    modPlaces: (params = {}) => request(`/moderator/places?${toQuery(params)}`),
    modPlace: (id) => request(`/moderator/places/${id}`),
    /** "Duyệt ghim tự động": { autoApprove, minPoints, perDay, ranks, waiting } */
    modPinSettings: () => request("/moderator/pin-settings"),
    modSavePinSettings: (body) => request("/moderator/pin-settings", { method: "PUT", body: JSON.stringify(body) }),
    /** The Moderator's map: { pins, truncated, limit, categories, prefectures } for { category, source, status, prefecture }. */
    modPlaceMap: (params = {}) => request(`/moderator/places/map?${toQuery(params)}`),
    modSearchOsm: (q) => request(`/moderator/places/osm-search?${toQuery({ q })}`),
    modPickOsm: (externalId) => request(`/moderator/places/osm/${encodeURIComponent(externalId)}`),
    modCreatePlace: (body) => post("/moderator/places", body),
    modUpdatePlace: (id, body) => request(`/moderator/places/${id}`, { method: "PUT", body: JSON.stringify(body) }),
    modRemovePlace: (id, reasonId, note) => post(`/moderator/places/${id}/remove`, { reasonId, note }),
    modRestorePlace: (id) => post(`/moderator/places/${id}/restore`),
    // "Gộp trùng lặp" (UC-M09): queue { items: [{ a, b, distance, level }], page, size, total }; compare { a, b, distance,
    // level, sameAuthors }; merge { keptId, mergedId, fields: { nameVi: "KEPT" | "MERGED", … }, confirmed }
    modMerges: (page = 0) => request(`/moderator/merges?${toQuery({ page })}`),
    modMergeCompare: (a, b) => request(`/moderator/merges/compare?${toQuery({ a, b })}`),
    modMergeSearch: (q, near) => request(`/moderator/merges/search?${toQuery({ q, near })}`),
    modMerge: (body) => post("/moderator/merges", body),
    modDismissPair: (aId, bId) => post("/moderator/merges/dismiss", { aId, bId }),
    // "Duyệt tag định danh" (UC-M01, UC-M02). params: { tag, q, page }; a request's photoUrl is the Moderator API
    modTagRequests: (params = {}) => request(`/moderator/tag-requests?${toQuery(params)}`),
    modTagRequest: (id) => request(`/moderator/tag-requests/${id}`),
    modApproveTag: (id) => post(`/moderator/tag-requests/${id}/approve`),
    modRejectTag: (id, reason) => post(`/moderator/tag-requests/${id}/reject`, { reason }),
    // "Báo cáo nội dung" (UC-M03, UC-M04). params: { tab: URGENT|NORMAL|REMOVED, kind, reason, page }
    modReports: (params = {}) => request(`/moderator/reports?${toQuery(params)}`),
    modReport: (id) => request(`/moderator/reports/${id}`),
    modRemoveReported: (id, body) => post(`/moderator/reports/${id}/remove`, body),
    modDismissReport: (id) => post(`/moderator/reports/${id}/dismiss`),
    modRestoreReported: (id) => post(`/moderator/reports/${id}/restore`),
    // "Chờ duyệt": content holding a suspicious word. params: { tab: WAITING|DONE, kind: POST|QA|ANSWER|COMMENT|REVIEW|
    // EVENT_REVIEW, page } → { ready, items, page, size, total, waitingCount } (ready false: the server's database has
    // no such content yet); an item adds { text, context, media, author, refuseReasons, version }. The decisions send
    // that version back: 409 when the author changed the text meanwhile or somebody else decided
    modHeld: (params = {}) => request(`/moderator/held?${toQuery(params)}`),
    modHeldItem: (id) => request(`/moderator/held/${encodeURIComponent(id)}`),
    modApproveHeld: (id, version) => post(`/moderator/held/${encodeURIComponent(id)}/approve`, { version }),
    modRefuseHeld: (id, { version, reason, note }) =>
        post(`/moderator/held/${encodeURIComponent(id)}/refuse`, { version, reason, note })
};

/** { q: "rác", topicIds: [1, 2] } → "q=r%C3%A1c&topicIds=1%2C2" (empty values are left out). */
function toQuery(params) {
    const query = new URLSearchParams();
    Object.entries(params).forEach(([key, value]) => {
        if (Array.isArray(value)) {
            if (value.length) {
                query.set(key, value.join(","));
            }
        } else if (value !== undefined && value !== null && value !== "") {
            query.set(key, value);
        }
    });
    return query.toString();
}

/** Returns the signed-in user, or null for a guest. */
export async function currentUser() {
    try {
        return await apiClient.me();
    } catch (error) {
        if (error.status === 401) {
            return null;
        }
        throw error;
    }
}
