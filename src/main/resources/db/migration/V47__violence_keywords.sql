-- Violence (MSG36): threats, violence for hire, weapons and bombs. Until now the list held none of it, except the
-- "cây súng" an Admin had added on one database.
--
-- Whole phrases, never one word: "giết", "chém", "bom", "dao", "đánh", "chết" are in "giết thời gian", "chém gió",
-- "bom tấn", "dao làm bếp", "đánh răng", "mệt chết" and would stop far more ordinary posts than threats.
--
--   BLOCK   a threat to somebody's face, violence offered or ordered, making a bomb: nothing else is written so.
--   REVIEW  the text waits for a Moderator (V46): weapons and fights, which news, questions and games name too.
--
-- Left out on purpose: "dọa giết", "đâm người", "giết người", "bạo lực", "hung khí" alone and every word for suicide.
-- They stand in the posts of victims, of people warning others and of people who need help, and such a post must not
-- wait. ContentFilter.EVERYDAY_PHRASES holds the ordinary phrases that share letters with a keyword of this file
-- ("đánh thuế", "rồi điền", "bơm xăng", "mà tàu trễ", "súng nước", "trồng cây súng").
--
-- INSERT IGNORE: a keyword an Admin already added is kept; the level below applies to it as well.

INSERT IGNORE INTO banned_keywords (keyword) VALUES
 -- threats
 ('giết mày'), ('giết chết mày'), ('giết chúng mày'), ('giết cả nhà mày'), ('chém mày'), ('chém chết mày'),
 ('đâm chết mày'), ('đánh chết mày'), ('đốt nhà mày'), ('đốt nhà nó'), ('mày chết đi'), ('đánh chết'),
 -- violence for hire
 ('nhận đánh thuê'), ('nhận chém thuê'), ('nhận giết thuê'), ('thuê giết người'), ('cách giết người'),
 ('đánh thuê'), ('chém thuê'), ('giết thuê'), ('chém mướn'),
 -- fights
 ('đâm chém'), ('chém nhau'), ('mang hung khí'),
 -- weapons
 ('cây súng'), ('khẩu súng'), ('súng ngắn'), ('súng thật'), ('đạn thật'), ('mua súng'), ('bán súng'),
 ('mã tấu'), ('dao găm'), ('roi điện'),
 -- bombs
 ('chế bom'), ('chế thuốc nổ'), ('chế tạo bom'), ('cách làm bom'), ('bom xăng'),
 -- Japanese and English
 ('殺すぞ'), ('ぶっ殺'), ('殺してやる'), ('死ね'), ('爆弾の作り方'), ('拳銃'),
 ('i will kill you'), ('i''ll kill you'), ('gonna kill you'), ('kill yourself'), ('how to make a bomb');

UPDATE banned_keywords SET level = 'REVIEW' WHERE keyword IN (
 'đốt nhà mày', 'đốt nhà nó', 'mày chết đi', 'đánh chết',
 'cách giết người', 'đánh thuê', 'chém thuê', 'giết thuê', 'chém mướn',
 'đâm chém', 'chém nhau', 'mang hung khí',
 'cây súng', 'khẩu súng', 'súng ngắn', 'súng thật', 'đạn thật', 'mua súng', 'bán súng',
 'mã tấu', 'dao găm', 'roi điện',
 'chế tạo bom', 'cách làm bom', 'bom xăng',
 '死ね', '拳銃');
