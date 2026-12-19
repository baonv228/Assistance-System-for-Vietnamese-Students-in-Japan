# Nhiệm vụ hằng ngày sau khối K2: thay đổi cho app di động

Khối K2 của đợt rút gọn database (V36, README mục 4.3, 4.14, 8.1) bỏ "xu". Nhiệm vụ hằng ngày giờ cộng thẳng **điểm
hạng** (`users.points`, "Lịch sử điểm"), không cần bước "Đổi" nữa. Hợp đồng gốc là `WEB_DAILY_QUESTS_PROMPT.md` ở repo
mobile (`design/`); tài liệu này chỉ ghi những gì đổi và thay mục 4, 5 của hợp đồng đó (phần xu, ví và "Đổi"). Mọi
khóa JSON cũ vẫn còn, nên bản app hiện tại không bị lỗi khi đọc, nhưng sẽ hiện số 0 ở những chỗ nói về xu (xem mục 6).

> **Trạng thái (18/12/2026):** code K2 nằm trên nhánh `ductq` của web, chưa commit, chưa lên senpaioi.com và chưa áp
> V36 lên database chung. Cho tới khi triển khai, máy chủ vẫn trả xu như cũ. Ngày triển khai sẽ báo trước cho nhóm app
> (và ghi vào đây), để nhóm phát hành bản app đọc `points` / `questPoints` trước hoặc cùng lúc.

## 1. Luật điểm mới

| Việc | Điểm | Dòng trong "Lịch sử điểm" (`reason`, nhãn) |
|---|---|---|
| Xong một nhiệm vụ | +1 | `QUEST_DONE`, "Nhiệm vụ hằng ngày", tiêu đề = tên nhiệm vụ, `link` `/quests` |
| Xong mọi nhiệm vụ trong ngày | +1 | `QUEST_DAY_DONE`, "Xong mọi nhiệm vụ trong ngày", tiêu đề "Nhiệm vụ ngày dd/MM", `link` `/quests` |
| Mỗi ngày thứ 7, 14, 21… liên tiếp | +3 | `QUEST_STREAK`, "Chuỗi ngày học", tiêu đề "Học N ngày liên tiếp", `link` `/quests` |

- Giới hạn chung: **10 điểm một tháng theo giờ Nhật** (từ 0:00 ngày 1 giờ Nhật), tính cả ba loại trên và cả số điểm đã
  "Đổi" từ xu trong tháng đó (dòng `COIN_EXCHANGE` cũ). Điểm thưởng 7 ngày cũng nằm trong giới hạn này.
- Khi đã đủ 10 điểm, nhiệm vụ vẫn được tính là xong (tiến độ, chuỗi ngày, thông báo vẫn có) nhưng không cộng điểm và
  không ghi dòng lịch sử nào. Phần còn thiếu không được bù sang tháng sau.
- Mỗi phần thưởng chỉ trả một lần (database có khóa duy nhất cho từng nhiệm vụ và từng ngày).
- Xu cũ bị bỏ, không đổi sang điểm (quyết định 17/12/2026).
- Thông báo `QUEST_STREAK`: "Bạn đã học 7 ngày liên tiếp. +3 điểm." Khi tháng đã đủ điểm thì chỉ còn "Bạn đã học 7 ngày
  liên tiếp." (vẫn gửi). `link` vẫn là `/quests`.
- Thông điệp của câu trả lời thẻ ghi nhớ và của sự kiện LISTEN: " Xong nhiệm vụ “…” · +1 điểm." (không có phần điểm
  khi nhiệm vụ đó không được cộng điểm).

## 2. API đã bỏ

| Gọi | Trả về |
|---|---|
| `GET /api/me/coins` ("Lịch sử xu") | khách 401; mọi vai trò đã đăng nhập (USER và nhân viên) **404** |
| `POST /api/me/coins/exchange` ("Đổi") | khách 401; thiếu token CSRF 403; đã đăng nhập **404** |
| `PUT /api/dev/coins` (API chỉ dùng khi test) | 404 (cả khi API test đang bật lẫn khi tắt) |

## 3. Khóa JSON cũ: còn nguyên, giá trị 0

Các khóa dưới đây vẫn có trong câu trả lời để bản app cũ đọc được, nhưng **luôn bằng 0**. Chúng chỉ bị bỏ sau khi bản
app đọc `points` / `questPoints` đã phát hành, vào một ngày thống nhất với nhóm app (chưa chốt; ngày đó sẽ ghi ở đây).
Không khóa nào bị bỏ ở khối K2:

- `GET /api/me/quests/today`: `quests[].coins`, `bonus.coins`, `streak.milestoneCoins`, `coinsToday`, `dailyCap`;
  `wallet.coins`, `wallet.rate`, `wallet.monthCap`, `wallet.exchangedThisMonth`, `wallet.exchangeableNow`.
- QuestChange (`POST /api/phrases/{id}/flash` → `data.quests`, `POST /api/me/quests/events` → `data`):
  `justCompleted[].coins`, `bonusCoins`, `streakMilestone.coins`, `coinsAwarded`, `coinsToday`, `dailyCap`, và các
  khóa xu của `wallet` như trên.
- `GET /api/me/home` → `quests`: `coinsToday`, `dailyCap`, `coins`, `exchangeableNow`.
- `GET /api/me/profile`: `coins`.

Trong `wallet`, các khóa `points` (= `users.points`), `rankName` và `monthResetAt` vẫn đúng như trước.

## 4. Khóa JSON mới

`questPoints` (cùng một dạng ở mọi nơi):

```json
"questPoints": {
  "thisMonth": 4,
  "monthCap": 10,
  "monthLeft": 6,
  "monthResetAt": "2026-12-31T15:00:00Z"
}
```

- `thisMonth`: số điểm nhiệm vụ đã cộng trong tháng (kể cả điểm "Đổi" từ xu trong tháng), `monthLeft` = max(0, 10 −
  `thisMonth`), `monthResetAt` = 0:00 giờ Nhật ngày 1 tháng sau.
- Có ở: `GET /api/me/quests/today` (`questPoints`), QuestChange (`questPoints`), `GET /api/me/home` → `quests.questPoints`.

Điểm của từng phần:

```json
// GET /api/me/quests/today
"quests": [{ "id": 81, "code": "FLASH_REVIEW", "coins": 0, "points": 1, "completed": true, ... }],
"bonus": { "coins": 0, "completed": false, "points": 1 },
"streak": { "current": 6, "best": 6, "todayDone": false, "every": 7, "milestoneCoins": 0, "milestonePoints": 3 }
```

- `quests[].points`: trước khi xong là điểm của luật (1, chưa trừ giới hạn tháng: xem `questPoints.monthLeft`); sau
  khi xong là số điểm đã nhận thật (0 nếu tháng đã đủ).
- `bonus.points`: điểm khi xong cả ngày (tương tự). `streak.milestonePoints`: điểm của mốc 7 ngày (3).

```json
// QuestChange
"justCompleted": [{ "id": 81, "code": "FLASH_REVIEW", "title": "Ôn 10 thẻ ghi nhớ", "coins": 0, "points": 1 }],
"bonusJustCompleted": true,
"bonusPoints": 1,
"streakMilestone": { "days": 7, "coins": 0, "points": 3 },
"pointsAwarded": 5,
"questPoints": { "thisMonth": 5, "monthCap": 10, "monthLeft": 5, "monthResetAt": "2026-12-31T15:00:00Z" }
```

- `pointsAwarded`: tổng điểm lần này (nhiệm vụ + cả ngày + mốc chuỗi). `bonusPoints`: phần của "xong cả ngày".

Luật điểm (để app hiện dòng giải thích mà không ghi cứng số), ở `GET /api/me/profile` (khóa cuối, thêm vào sau các
khóa cũ):

```json
"questPointRule": { "perQuest": 1, "dayBonus": 1, "streakEvery": 7, "streakPoints": 3, "monthCap": 10 }
```

- Lấy từ cấu hình `app.quests.points-per-quest`, `bonus-points`, `streak-every`, `streak-points`,
  `points-month-cap` của máy chủ; trang "Tôi" của web đọc khóa này. Nếu khóa không có (máy chủ chưa lên K2) thì đừng
  hiện dòng luật.

Hạng (`wallet.rankName`, các hạng trong `GET /api/me/profile` → `ranks`) không đổi: ba hạng Người mới (0 điểm), Người chỉ
đường (100), Senpai tin cậy (300), nay là hằng số trong code của web thay cho bảng `ranks`.

## 5. "Lịch sử điểm" (`GET /api/me/points`)

- Thay cho "Lịch sử xu". Mỗi dòng nhiệm vụ có `reasonLabel`, `title` và `link` `/quests` như bảng ở mục 1.
- Dòng "Đổi xu nhiệm vụ" cũ (`COIN_EXCHANGE`) vẫn còn, nhưng `title` và `link` là `null` (không còn trang xu để mở).

## 6. Bản app hiện tại sẽ hiện gì (không lỗi, nhưng chữ sai)

Với các khóa xu bằng 0, bản app đang phát hành sẽ hiện:

1. "Đã xong nhiệm vụ · đã đủ xu hôm nay" sau mỗi nhiệm vụ (`flashcard_screen.dart:441`, vì `quest.coins == 0`).
2. "Đã đổi đủ 0 điểm tháng này. Đổi tiếp từ ngày 1/1." trong thẻ ví (`coin_wallet_card.dart:23–30`: `monthLeft` bị
   giới hạn theo `monthCap` 0 nên luôn "đã đủ").
3. "Ví xu · 0 xu" và "Xu hôm nay 0/0".
4. "Lịch sử xu" và nút "Đổi" báo lỗi chung của app (máy chủ trả 404).

Không có màn hình nào bị treo. Bản app mới nên đọc `points` / `questPoints`, bỏ ví xu và "Lịch sử xu", dẫn tới "Lịch sử
điểm", rồi mới phát hành rộng.

## 7. API chỉ dùng khi test (`/api/dev/**`)

- `DELETE /api/dev/quests/today`: xóa nhiệm vụ hôm nay, danh sách mục đã đếm, ngày đã xong, thông báo chuỗi của hôm nay
  **và lấy lại số điểm** chúng đã cộng (dòng `QUEST_DONE` của nhiệm vụ hôm nay, `QUEST_DAY_DONE` / `QUEST_STREAK` của
  ngày hôm nay; điểm không xuống dưới 0). Câu trả lời vẫn là `wallet` như trước (khóa xu bằng 0).
- `DELETE /api/dev/quests/today?clearMonth=true`: như trên, thêm xóa mọi dòng điểm nhiệm vụ của tháng này (giờ Nhật)
  để thử lại giới hạn 10 điểm. Dòng "Đổi xu" (`COIN_EXCHANGE`) không bị xóa.
- `POST /api/dev/quests/history {doneDays}` và `PUT /api/dev/quests/today {codes}`: không đổi (không cộng điểm).
- `PUT /api/dev/coins`: đã bỏ (404).
