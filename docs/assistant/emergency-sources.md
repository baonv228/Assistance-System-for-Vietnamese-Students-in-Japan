# "Khẩn cấp": where every number comes from

Research notes behind the seed rows of `V29__emergency_contacts.sql` (agent E). Rule of the brief: a number is stored
only when an official page read that day shows it; the row keeps that page as `source_url` and the reading date as
`verified_on`. Every page below was read on **08/12/2026** (the brief said 07/12, but the reading happened the day
after, so the rows say 2026-12-08). After that, the Admin keeps the list on `/admin/emergency` (each change sets
the new source and date).

## Numbers kept

| Group | Name on the page | Number | Source (read 08/12/2026) | What the page says |
|---|---|---|---|---|
| URGENT | Cảnh sát | 110 | https://www.pref.aichi.jp/syakaikatsudo/tabunka/information/emergency/ | Traffic accidents and crimes; nationwide, 24 hours, free; the call may be passed to an interpreter (three-way call); public phones: press the red emergency button. Minato City's easy-Japanese page adds "foreign languages can be used". |
| URGENT | Cứu hỏa và cấp cứu | 119 | same Aichi page | Fire, injury, sudden illness; nationwide, 24 hours, free; may support several languages; say "fire" or "ambulance", then place and name. |
| URGENT | Tai nạn, sự cố trên biển | 118 | https://www.kaiho.mlit.go.jp/doc/tel118.html | Japan Coast Guard emergency number for incidents and accidents at sea; say when, where, what happened. |
| MEDICAL | Tư vấn cấp cứu #7119 | #7119 | https://www.fdma.go.jp/mission/enrichment/appropriate/appropriate007.html | Doctors and nurses advise whether to call an ambulance or go to hospital now; run in 42 areas (Tokyo, Saitama, Chiba, Kanagawa, Kyoto, Osaka, Hyogo, Fukuoka…); other areas have their own numbers. |
| MEDICAL | Trung tâm tư vấn cấp cứu Tokyo | 03-3212-2323 | https://www.city.minato.tokyo.jp/easyjp/accidentanddisaster/crime.html | Tokyo Fire Department: "#7119 or 03-3212-2323", 24 hours, every day; tells you hospitals, advises whether to call an ambulance. |
| MEDICAL | AMDA – tư vấn y tế đa ngôn ngữ | 0120-339-266 (03-6233-9266) | https://www.amdamedicalcenter.com/activities | NPO AMDA International Medical Information Center, "多言語相談電話": helps find a medical institution and explains the health and welfare system to people who do not speak Japanese. Hours and languages per day are not on that page (its Vietnamese page answered 403 later the same day). |
| EMBASSY | Đại sứ quán Việt Nam tại Nhật Bản (Tokyo) | 03-3466-3311 (also 3313, 3314) | https://www.jetro.go.jp/world/asia/vn/invest_01.html | 駐日ベトナム社会主義共和国大使館, 東京都渋谷区元代々木町50-11, Tel 03-3466-3311, 03-3466-3313, 03-3466-3314. |
| EMBASSY | Tổng Lãnh sự quán Osaka – tổng đài | 072-221-6666 | https://vnconsulate-osaka.org/vi | 4-2-15 Ichinocho Higashi, Sakai-ku, Sakai-shi, Osaka; "Tổng đài: +81-72-221-6666". |
| EMBASSY | Tổng Lãnh sự quán Osaka – hotline bảo hộ công dân | 090-4769-6789 | https://vnconsulate-osaka.org/vi | "Hotline Bảo hộ công dân: +81-90-4769-6789". |
| EMBASSY | Tổng Lãnh sự quán Fukuoka – tổng đài, bảo hộ công dân | 092-263-7668 | https://vnconsulate-fukuoka.org/vi | 4F Aqua Hakata, 5-3-8 Nakasu, Hakata-ku, Fukuoka-shi; consular matters and citizen protection: (+81) 92 263 7668. |
| EMBASSY | Tổng Lãnh sự quán Fukuoka – khẩn cấp ngày nghỉ | 080-3984-6668 | https://vnconsulate-fukuoka.org/vi | "Trường hợp khẩn cấp vào ngày nghỉ cuối tuần và nghỉ lễ: 080 3984 6668 hoặc 080 4279 7302". |
| EMBASSY | Tổng Lãnh sự quán Fukuoka – khẩn cấp ngày nghỉ (số 2) | 080-4279-7302 | same | same line. |
| SUPPORT | Tư vấn cảnh sát (không khẩn cấp) | #9110 | https://www.gov-online.go.jp/kurashinosodan/list/ct_bouhan.html | Nationwide number for police consultation that is not an emergency; connects to the police of the caller's prefecture; nights, weekends and holidays: duty staff or voice guidance; mobiles OK; not from dial phones and some IP phones. |
| SUPPORT | Cảnh sát Tokyo – đường dây tiếng Anh | 03-3501-0110 | https://www.japan.travel/vi/plan/emergencies/ | Tokyo Metropolitan Police English hotline, 24/7, all year. |
| SUPPORT | Japan Visitor Hotline (JNTO) | 050-3816-2787 | https://www.japan.travel/vi/plan/emergencies/ | JNTO emergency hotline (illness, disasters…), 24/7; English, Chinese, Korean, Japanese. |
| SUPPORT | Trung tâm hỗ trợ lưu trú FRESC | 0570-011000 | https://www.moj.go.jp/isa/support/fresc/fresc_4.html | Weekdays 9:00–17:00 (closed weekends, holidays, New Year); Japanese or English guidance, then choose the office (Tokyo Immigration Bureau, Tokyo Labour Bureau, human rights, Houterasu, visa…); IP phones and from abroad: 03-5363-3013. |
| SUPPORT | Trung tâm thông tin lưu trú (Cục Xuất nhập cảnh) | 0570-013904 | https://www.moj.go.jp/isa/consultation/center/index.html | Questions about entry and residence procedures, from anywhere in Japan; weekdays 8:30–17:15 (not 29/12–3/1); languages include Vietnamese. |
| SUPPORT | Tư vấn cho lao động nước ngoài (tiếng Việt) | 0570-001-706 | https://www.check-roudou.mhlw.go.jp/soudan/foreigner_vnm.html | MHLW: working conditions, in Vietnamese, Monday–Friday 10:00–15:00 (lunch 12:00–13:00), closed 29/12–3/1. |
| SUPPORT | Đường dây nóng điều kiện lao động (tiếng Việt) | 0120-531-406 | same MHLW page | Outside the Labour Bureaus' hours; Vietnamese on Tuesday, Wednesday, Friday–Sunday; weekdays 17:00–22:00, days off 9:00–21:00; closed 29/12–3/1. |
| SUPPORT | Tư vấn nhân quyền bằng tiếng nước ngoài | 0570-090-911 | https://www.moj.go.jp/isa/support/fresc/fresc_4.html | 外国語人権相談ダイヤル (Legal Affairs Bureau); 11 languages incl. Vietnamese. |
| SUPPORT | Pháp Terasu – thông tin pháp lý | 0570-078377 | https://www.moj.go.jp/isa/support/fresc/fresc_4.html | Japan Legal Support Center (Houterasu), "other languages" line; 11 languages incl. Vietnamese. |
| SUPPORT | Yorisoi Hotline | 0120-279-338 | https://www.since2011.net/yorisoi/ | Free, nationwide, confidential; voice guidance offers "外国語による相談" incl. Vietnamese; from Fukushima 0120-279-226. Hours are not stated. |
| SUPPORT | Đường dây SOS cho thực tập sinh kỹ năng (OTIT) | 0120-250-168 | https://www.moj.go.jp/isa/content/001469514.pdf | ISA/MHLW/OTIT leaflet in Vietnamese: free Vietnamese line for technical interns in difficulty; Monday–Friday 11:00–19:00, Saturday 9:00–17:00. |
| DISASTER | Tổng đài nhắn tin khi có thiên tai | 171 | https://www.ntt-east.co.jp/saigai/voice171/ | NTT "voice message board", started when an earthquake, eruption… makes calls to the area hard to get through (and on trial days). |

`dial` = the number as typed into the phone (digits, `#`, `*`, `+`): the page encodes `#` as `%23` in `tel:` links,
since `tel:#7119` would end at the `#`.

## Left out (could not be checked on an official page that day)

- **Embassy in Tokyo, citizen-protection hotline** (often quoted as 080-3590-9136) and the embassy's own contact page:
  vnembassy-jp.org and vnembassy-jp.mofa.gov.vn did not answer from this network (TCP timeout). The switchboard is
  kept from JETRO's page instead.
- **Ministry of Foreign Affairs of Vietnam, citizen-protection hotline** (+84 981 84 84 84): baohocongdan.mofa.gov.vn
  and lanhsuvietnam.gov.vn did not answer.
- **Consulates' jurisdictions** (which prefectures each consulate serves): not stated on the pages read.
- **Japan's MOFA list of embassies** (403), **the Japanese Embassy in Hanoi's PDFs** (403): not needed for the page.
- **TELL Lifeline** 03-5774-0992 (English, 9:00–17:00, on the JNTO page): English only, left for the Admin to add if
  wanted.
- **JNTO tourist information** 050-3416-0010: travel information, not an emergency.
- **Tokyo Labour Bureau consultation for foreigners** 03-5361-8728 (FRESC page): Tokyo only and no hours; the two
  nationwide MHLW Vietnamese lines cover it.
- npa.go.jp's #9110 pages answered 404; the government's portal page (gov-online.go.jp) was used.

## Japanese phrases on "Đưa cho người xung quanh xem"

Written by the team (not quoted from a source), checked against the call flow the Aichi and Minato pages describe
(say fire or ambulance first, then the place, then your name):

| Japanese | Romaji | Tiếng Việt |
|---|---|---|
| 救急車をお願いします。 | Kyūkyūsha o onegai shimasu. | Làm ơn gọi xe cấp cứu. |
| 火事です。 | Kaji desu. | Có cháy. |
| 警察を呼んでください。 | Keisatsu o yonde kudasai. | Làm ơn gọi cảnh sát. |
| 住所は〇〇です。 | Jūsho wa … desu. | Địa chỉ là … |
| 〇〇駅の近くです。 | … eki no chikaku desu. | Gần ga … |
| 日本語が話せません。 | Nihongo ga hanasemasen. | Tôi không nói được tiếng Nhật. |
| ベトナム語の通訳をお願いします。 | Betonamugo no tsūyaku o onegai shimasu. | Làm ơn cho tôi phiên dịch tiếng Việt. |
| ここに電話してください。 | Koko ni denwa shite kudasai. | Làm ơn gọi giúp tôi số này. |
