# API tab Ôn tập

Mọi API cần `Authorization: Bearer <accessToken>`. Kết quả nằm trong `data` của envelope chung.

## `GET /api/v1/review/summary`

Việc cần ôn hôm nay (giờ Việt Nam).

```json
{
  "dueWords": 18, "dueLevel": 1, "weakSentences": 6, "wordMistakes": 9,
  "estimatedMinutes": 8, "reviewedToday": 0, "streakDays": 3,
  "week": [{ "date": "2026-12-21", "studied": true, "today": false }],
  "forecast": [{ "date": "2026-12-23", "count": 12 }],
  "frequentMistakes": [{ "level": 1, "entryNumber": 12, "hanzi": "再见", "pinyin": "zàijiàn",
    "meaning": "tạm biệt", "audioPath": "/audio/hsk/3.0-2025/1/12.m4a", "wrongCount": 4,
    "confusedWith": "谢谢", "lastWrongAt": "2026-12-21T09:00:00Z" }]
}
```

- `dueWords`: từ đến hạn ôn trước hết hôm nay (kể cả quá hạn); `dueLevel`: cấp có nhiều từ đến hạn nhất (`null` nếu không có).
- `weakSentences`: câu nghe chép dưới 80% còn trong Sổ lỗi; `wordMistakes`: số từ trong Sổ lỗi.
- `estimatedMinutes`: ~15 giây mỗi từ, ~40 giây mỗi câu.
- `reviewedToday`: số từ đã ôn hôm nay.
- `week`: thứ Hai → Chủ nhật tuần này; `forecast`: số từ đến hạn 7 ngày tới, bắt đầu từ ngày mai.
- `frequentMistakes`: 3 từ sai nhiều nhất.

## `GET /api/v1/review/mistakes/words`

Sổ lỗi từ vựng (tối đa 200), sai nhiều nhất trước; mỗi phần tử giống `frequentMistakes`.

Từ vào sổ khi `POST /api/v1/hsk/reviews` gửi `"result": "FORGOT"`. Có thể gửi thêm `"answer"` (đáp án đã chọn, tối đa 64 ký tự) để hiện "Nhầm với …". Đúng 3 lần liên tiếp thì từ rời sổ.

## `GET /api/v1/review/mistakes/sentences`

Câu nghe chép điểm thấp (tối đa 200), mới nhất trước:

```json
[{ "lessonId": "…", "lessonTitle": "Hỏi giá", "coverGradient": 2, "hskLevel": 1,
   "sentenceId": "s2", "sentenceIndex": 2, "text": "多少钱？", "pinyin": "duō shǎo qián?",
   "vi": "Bao nhiêu tiền?", "score": 50, "wrongIndexes": [0, 1], "updatedAt": "…" }]
```

`sentenceIndex` bắt đầu từ 1; `wrongIndexes` là vị trí ký tự (tính cả dấu câu) bị chép sai hoặc phải xem.

## `PUT /api/v1/lessons/{id}/sentences/{sentenceId}/result`

Gửi sau khi chấm một câu nghe chép.

```json
{ "score": 50, "wrong_indexes": [0, 1] }
```

Trả `{ "in_mistakes": true }`. Điểm dưới 80 thì câu vào (hoặc cập nhật trong) Sổ lỗi, từ 80 trở lên thì rời sổ. Câu không thuộc phiên bản hiện tại của bài hoặc vị trí ngoài câu → 400; bài không tồn tại hoặc chưa xuất bản → 404.
