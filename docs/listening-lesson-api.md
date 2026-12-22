# Hợp đồng API bài nghe cho TingTing CMS

Đặc tả dựa trên giao diện bài nghe của TingTingCms tại commit `aa4d87e`. CMS hiện lưu bài nghe trong trình duyệt và đã gọi Workhub để tạo transcript YouTube. Workhub lưu bài qua các API dưới đây. CMS cần cập nhật datasource bài nghe để gọi chúng.

## 1. API quản trị

Base URL là `/api/v1`. Các route `/admin/**` dùng Bearer token Workhub và quyền `ADMIN` hoặc `EDITOR`. Phản hồi dùng envelope Workhub với `code: 0` khi thành công và `message` khi có lỗi.

| Phương thức và đường dẫn | Thao tác trên CMS | Kết quả |
| --- | --- | --- |
| `GET /admin/lessons` | Danh sách, tìm kiếm, lọc HSK | HTTP 200, trang thẻ bài nghe |
| `GET /admin/lessons/{id}` | Mở bài để chỉnh sửa | HTTP 200, bài đầy đủ gồm các câu |
| `POST /admin/lessons` | Lưu nháp hoặc đăng bài mới | HTTP 201, bài đầy đủ với ID và revision do máy chủ cấp |
| `PUT /admin/lessons/{id}` | Lưu chỉnh sửa hoặc đăng nháp đang mở | HTTP 200, bài đầy đủ với revision mới |
| `POST /admin/audio/transcripts` | Tạo transcript từ file M4A, MP3 hoặc MP4 | HTTP 200, cue tính từ đầu tệp |
| `POST /admin/youtube/transcripts` | Tạo transcript từ video hoặc đoạn YouTube | HTTP 200, danh sách cue để biên tập viên xem và chọn |
| `POST /admin/vocab/ai-suggest` | AI gợi ý nghĩa, từ loại, Hán Việt, HSK, chiết tự, ví dụ cho một từ mới | HTTP 200, cùng định dạng `vocabulary[]` của transcript |

Với `PUT`, gửi toàn bộ dữ liệu soạn bài cùng `revision` từ lần đọc hoặc lưu gần nhất. Ghi thông tin bài, trạng thái và danh sách câu trong cùng giao dịch. Hai lần lưu cùng revision chỉ có một lần thành công. Lần còn lại nhận HTTP 409 và cần tải lại trước khi lưu tiếp. Cùng một thao tác lưu có thể chuyển `draft` thành `live`. Với bài đang `live`, hành động lưu hiện tại trên CMS giữ trạng thái `live`.

### Danh sách

`GET /admin/lessons?q=mua&hskLevel=1&status=live&page=0&size=20`

Các bộ lọc đều tùy chọn. `q` tìm trong tiêu đề, chữ trên ảnh bìa, chữ Hán và nghĩa tiếng Việt của các câu. `hskLevel` nhận 1–6. `status` nhận `draft` hoặc `live`. `page` bắt đầu từ 0, `size` mặc định 20, tối đa 100. Sắp xếp theo lần cập nhật gần nhất, dùng ID làm khóa phụ để ổn định phân trang.

Ví dụ HTTP 200:

```json
{
  "code": 0,
  "data": {
    "items": [
      {
        "id": "2d1b83c1-aed2-435c-bc3d-e4fa144dd9b0",
        "title": "Hỏi giá ở chợ",
        "cover_text": "问价格",
        "topic": "Mua sắm",
        "hsk_level": 1,
        "cover_gradient": 0,
        "duration": "01:15",
        "listen_count": "0",
        "status": "live",
        "video_source": "youtube",
        "sentence_count": 2
      }
    ],
    "page": 0,
    "size": 20,
    "totalItems": 1,
    "totalPages": 1
  }
}
```

CMS nhóm thẻ theo `topic` và đọc `sentence_count` để hiện số câu. Phần tìm kiếm gửi bộ lọc đến server để tìm trên toàn bộ danh sách. Chi tiết câu chỉ tải khi mở bài.

### Tạo, đọc chi tiết và sửa

Ví dụ body của `POST /admin/lessons` để tạo một bài sẵn sàng xuất bản:

```json
{
  "title": "Hỏi giá ở chợ",
  "cover_text": "问价格",
  "topic": "Mua sắm",
  "hsk_level": 1,
  "cover_gradient": 0,
  "status": "live",
  "video_url": "",
  "video_source": "youtube",
  "youtube": {
    "url": "https://www.youtube.com/watch?v=q8Tz3mLr0Vk",
    "video_id": "q8Tz3mLr0Vk",
    "title": "Hội thoại tại chợ",
    "video_duration": 510,
    "clip_start": 260,
    "clip_end": 335
  },
  "dictation_level": "Dễ · gợi ý pinyin",
  "sentences": [
    {
      "id": "sentence-1",
      "start": 2,
      "end": 6.5,
      "text": "你好，这个多少钱？",
      "pinyin": "nǐ hǎo, zhè ge duō shǎo qián?",
      "vi": "Chào bạn, cái này bao nhiêu tiền?"
    },
    {
      "id": "sentence-2",
      "start": 7,
      "end": 10.6,
      "text": "十五块。",
      "pinyin": "shí wǔ kuài",
      "vi": "Mười lăm tệ."
    }
  ]
}
```

`POST`, `GET` chi tiết và `PUT` trả cùng cấu trúc bài trong `data`, bổ sung `id` (UUID của bài), `revision` (số nguyên), `duration` (hiển thị `mm:ss`) và `listen_count` (chuỗi cho thẻ CMS). Server tính `duration` từ đoạn video và quản lý lượt nghe. `POST` có thể trả header `Location` trỏ tới URL chi tiết. Với `PUT`, ID lấy từ URL. ID từng câu là chuỗi duy nhất trong bài, tối đa 100 ký tự, và được giữ qua các lần chỉnh sửa. Mỗi bài lưu tối đa 500 câu.

| Trường | Quy tắc |
| --- | --- |
| `title`, `cover_text` | Tên bài sau khi trim là bắt buộc. Tên bài tối đa 200 ký tự. Chữ bìa tối đa 8 ký tự, bắt buộc khi đăng. |
| `topic` | Dùng đúng nhãn của màn hình: `Hội thoại hằng ngày`, `Truyện ngắn`, `Du lịch`, `Mua sắm`. |
| `hsk_level`, `cover_gradient` | HSK là số nguyên 1–6. Màu bìa là chỉ số 0–6. |
| `dictation_level` | `Dễ · gợi ý pinyin`, `Vừa · gợi ý số chữ`, `Khó · không gợi ý`. |
| `video_source`, `youtube`, `video_url` | Với `youtube`, link phải khớp `video_id` và `video_url` là chuỗi rỗng. Với `file`, `youtube` là `null` và backend cấp `video_url` sau khi lưu tệp. |
| `status: draft` | Có thể lưu khi chưa chọn đoạn hoặc chưa có câu. Mốc chưa nhập là `null`, danh sách chưa có câu là `[]`. Nếu đã nhập link YouTube thì link phải hợp lệ. |
| `status: live` | Phải có nguồn phát tối đa 180 giây và ít nhất một câu có chữ. Với YouTube, hai mốc phải thỏa `0 ≤ clip_start < clip_end`, dài tối đa 180 giây. Nếu biết thời lượng video gốc, mốc cuối không được vượt thời lượng đó ngoài sai số 0,5 giây CMS đang dùng. |
| `sentences[].start`, `sentences[].end` | Giây tính từ đầu đoạn bài nghe. Khi đăng, mỗi câu phải đủ mốc, thỏa `0 ≤ start < end ≤ thời lượng bài`, theo thứ tự và không chồng nhau. |
| `sentences[].text`, `pinyin`, `vi` | `text` là chữ Hán của câu. CMS bỏ dòng trống khi lưu. Pinyin và bản dịch là nội dung biên tập được, có thể để chuỗi rỗng. |

### Lưu bài kèm tệp

Khi có tệp mới, dùng cùng endpoint POST hoặc PUT với `multipart/form-data`. Phần `lesson` là JSON có `video_source: "file"`, `youtube: null`, `video_url: ""`. Phần `file` là tệp M4A, MP3 hoặc MP4 có track âm thanh, tối đa 24 MB.

```bash
curl -sS http://localhost:8081/api/v1/admin/lessons \
  -H "Authorization: Bearer $CMS_TOKEN" \
  -F 'lesson=@lesson.json;type=application/json' \
  -F 'file=@lesson.m4a'
```

Để thay tệp, dùng PUT với ID trên URL và `revision` trong phần `lesson`. Khi sửa nội dung hoặc xuất bản bài đã lưu tệp, gửi JSON như trước. Backend giữ tệp hiện tại và dùng thời lượng do `ffprobe` đo để kiểm tra mốc câu. Mốc câu tính từ đầu tệp. Bản nháp có thể lưu trước khi có tệp. Khi đăng, phải có tệp và thời lượng tối đa 180 giây.

Response lưu bài trả `media_duration_seconds` và `video_url` dạng `/api/v1/lessons/{id}/media`. CMS đọc tệp qua `GET /admin/lessons/{id}/media` với token có quyền CMS. App học đọc qua `GET /lessons/{id}/media` với token người học, chỉ khi bài đã đăng. Hai endpoint trả dữ liệu media và hỗ trợ HTTP Range. Migration `V28` lưu tệp trong PostgreSQL. Lưu bài không chạy lại transcript.

### Xóa và hoàn tác

- `DELETE /api/v1/admin/lessons/{id}?revision=1` trả HTTP 204. Bản nháp có thể xóa bằng quyền `ADMIN` hoặc `EDITOR`. Xóa bài đã đăng cần `ADMIN`. Revision cũ trả 409. Revision có trong phản hồi danh sách và chi tiết.
- `POST /api/v1/admin/lessons/{id}/restore?revision=2` trả HTTP 200 với bài đầy đủ và revision mới. Tham số tùy chọn `revision` là revision sau khi xóa (revision gửi ở lệnh DELETE cộng 1). CMS dùng giá trị này để nút hoàn tác chỉ khôi phục đúng lần xóa vừa thực hiện. Khôi phục bài đã đăng cần `ADMIN`.

Xóa ẩn bài và tệp khỏi CMS lẫn app học. Khôi phục trả bài về trạng thái trước khi xóa, giữ nguyên câu và tệp. CMS hiển thị nút hoàn tác trong 10 giây. `GET /api/v1/auth/me` trả thêm `roles` để CMS hiển thị đúng thao tác theo quyền.

## 2. Transcript và dịch tự nhiên

Endpoint hiện có nhận body sau:

```json
{"videoId":"q8Tz3mLr0Vk","language":"zh","start":260,"end":335}
```

`start` và `end` tính trên **video gốc**. Nếu chưa chọn đủ đoạn, CMS gửi cả hai là `null`. Workhub ưu tiên phụ đề thủ công, phụ đề tự động rồi nhận dạng giọng nói. Các giá trị `data.source` là `captions`, `auto_captions` và `speech`. Cue trả về có `start`, `end` có thể `null`, `text` và `pinyin`. Thời gian chờ phía CMS là 180 giây.

Khi biên tập viên chọn cue, CMS tự trừ `clip_start` để đổi sang mốc lưu bài. Ví dụ cue bắt đầu ở giây 262, đoạn bắt đầu ở giây 260, câu được lưu với `start: 2`. Việc tạo transcript không tự lưu bài.

Gửi `translate: true` để yêu cầu **Dịch sang tiếng Việt**. Mỗi cue trả thêm `vi`. Dịch theo nhóm câu liền nhau để giữ ngữ cảnh, rồi ghép kết quả theo thứ tự từng cue. Dùng `GEMINI_API_KEY` trên backend và có thể đặt `TRANSCRIPT_TRANSLATION_MODEL` (mặc định `gemini-3.8-flash`). Yêu cầu dịch có thể phát sinh phí Gemini. Nếu thiếu key, yêu cầu vượt giới hạn dịch tự động (300 câu, 1.000 ký tự mỗi câu), hết thời gian hoặc provider lỗi, API vẫn trả transcript với `vi` rỗng. CMS hiện đọc pinyin từ transcript. Để nhận bản dịch tự động, cần bổ sung `vi` vào schema cue, mapper và hàm nhập câu. DTO lưu bài đã có `sentences[].vi`.

### Tạo transcript từ tệp

`POST /admin/audio/transcripts` dùng `multipart/form-data`. Truyền `file` và tùy chọn `translate=true`. Phần mở rộng M4A, MP3 hoặc MP4 không phân biệt chữ hoa và chữ thường. MP4 phải có track âm thanh. Giới hạn 24 MB và `TRANSCRIPT_MAX_SPEECH_SECONDS` (mặc định 300). Backend dùng `ffprobe` để kiểm tra tệp và Groq Whisper để nhận dạng tiếng Trung.

Phản hồi có cùng cấu trúc với transcript YouTube, với `source: "speech"` và mốc tính từ đầu tệp. HTTP 400 cho tệp rỗng, sai định dạng hoặc thiếu track audio, 413 khi vượt kích thước hoặc thời lượng, 404 khi không tìm được lời thoại tiếng Trung. Backend xóa tệp tạm sau khi xử lý.

## 3. API cho app học

Hai route đọc là đủ để bài đã đăng xuất hiện trên app. Dùng quyền người học theo cơ chế xác thực hiện có của Workhub.

| Phương thức và đường dẫn | Dữ liệu |
| --- | --- |
| `GET /lessons?hskLevel=1&topic=Mua%20sắm&page=0&size=20` | Danh sách phân trang chỉ gồm bài `live`, với các trường thẻ như ở CMS. |
| `GET /lessons/{id}` | Chi tiết bài `live`, gồm video, mốc đoạn và các câu. Trả 404 cho bài nháp hoặc ID không tồn tại. |

App phát YouTube trong đoạn đã lưu. Nếu gọi trình phát bằng mốc video gốc, app cộng `clip_start` với mốc của câu. CMS hiện chưa có thao tác quản trị lượt nghe hoặc chấm bài, nên hai API đọc này chỉ phục vụ hiển thị và phát nội dung.

### Đồng bộ tiến độ bài nghe

Mobile dùng Bearer token của người học cho cả hai endpoint. Backend lấy ID người học từ token và lưu theo bộ khóa `user_id`, `lesson_id`, `lesson_revision`.

```bash
curl -fsS "$BASE_URL/lessons/$LESSON_ID/progress" \
  -H "Authorization: Bearer $LEARNER_TOKEN"

curl -fsS -X PUT "$BASE_URL/lessons/$LESSON_ID/progress" \
  -H "Authorization: Bearer $LEARNER_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"revision":2,"position_seconds":6.5,"completed_sentence_ids":["sentence-1"]}'
```

`BASE_URL` có hậu tố `/api/v1`. Lấy `revision` và ID câu từ chi tiết bài hiện tại. `position_seconds` tính từ đầu bài nghe, kể cả nguồn YouTube. Có thể gửi `completed_sentence_ids: []` nếu chỉ lưu vị trí. Server gộp các ID câu đã hoàn thành trong cùng phiên bản để tiến độ từ hai thiết bị không ghi đè nhau. Vị trí nghe lấy theo lần lưu được server chấp nhận gần nhất.

Cả GET và PUT trả HTTP 200 với cấu trúc sau trong envelope Workhub:

```json
{
  "code": 0,
  "data": {
    "lesson_id": "2d1b83c1-aed2-435c-bc3d-e4fa144dd9b0",
    "revision": 2,
    "position_seconds": 6.5,
    "completed_sentence_ids": ["sentence-1"],
    "sentence_count": 2,
    "completed": false,
    "updated_at": "2026-12-02T11:00:00Z"
  }
}
```

GET trả tiến độ của revision hiện tại. Nếu phiên bản đó chưa có tiến độ, GET trả vị trí `0`, danh sách câu rỗng và `updated_at: null`. Để chuyển dữ liệu cục bộ lên server, mobile có thể PUT tiến độ cũ sau khi xác nhận revision khớp, rồi dùng response làm trạng thái đã đồng bộ. Sau khi đổi máy, GET khi mở bài.

PUT với revision cũ trả 409. Tải lại chi tiết bài và đọc tiến độ mới trước khi lưu tiếp. GET và PUT trả 404 cho bài nháp, đã xóa hoặc không tồn tại. PUT trả 400 nếu vị trí vượt thời lượng hoặc ID câu không thuộc phiên bản hiện tại.

### Ghi lượt nghe

Khi trình phát bắt đầu một lượt nghe mới, app tạo một UUID và gửi:

```http
POST /api/v1/lessons/{id}/listens
Authorization: Bearer <accessToken>
Content-Type: application/json

{"playback_id":"b8c0c71d-c948-484a-977c-30691b715901"}
```

Dùng cùng UUID khi gửi lại do lỗi mạng hoặc khi tiếp tục sau khi tạm dừng. Khi người dùng bắt đầu một lượt phát mới, tạo UUID mới. Backend đếm một lần cho mỗi bộ (người dùng, bài nghe, UUID). Phản hồi HTTP 200 có `data.listen_count`, tổng số lượt của bài trên tất cả tài khoản, giữ kiểu chuỗi như ở danh sách và chi tiết bài. GET bài, tải media và đồng bộ tiến độ đều không tăng bộ đếm. Bài nháp, bài đã xóa và ID không tồn tại trả 404.

### Thống kê cá nhân

`GET /api/v1/users/me/learning-stats` dùng Bearer token và trả các trường sau trong `data`:

```json
{"streakDays":7,"learnedWords":248,"completedLessons":12}
```

- `streakDays` đếm các ngày học liền nhau theo giờ Việt Nam, tính từ hôm nay nếu đã học, hoặc từ hôm qua nếu hôm nay chưa học. Ôn từ, chuyển một từ sang trạng thái đã bắt đầu học, ghi lượt nghe và lưu tiến độ nghe có nội dung đều ghi nhận ngày học.
- `learnedWords` đếm từ HSK đang ở trạng thái `LEARNING` hoặc `MASTERED` trong bộ từ hiện hành. Đặt lại một từ thành `NOT_STARTED` loại từ đó khỏi tổng.
- `completedLessons` đếm mỗi bài một lần khi người dùng đã hoàn thành đủ các câu. Sửa bài sang revision mới giữ thành tích đã ghi. Tiến độ từng câu tiếp tục theo revision hiện tại.

Migration V31 khôi phục ngày học từ các mốc tiến độ còn lưu và khôi phục bài hoàn thành từ tiến độ khớp revision khi chạy migration.

## 4. Mã lỗi và thay đổi cần nối ở FE

| HTTP | Cách dùng |
| --- | --- |
| 400 | Dữ liệu bài sai. CMS đọc `message` từ response để hiển thị lỗi. |
| 401 | Thiếu hoặc hết hạn token. Dùng luồng refresh Workhub hiện có. |
| 403 | Tài khoản thiếu quyền quản trị. |
| 404 | Bài không tồn tại, app yêu cầu bài chưa đăng, hoặc endpoint transcript không tìm được cue. |
| 409 | Revision cũ. CMS giữ nội dung đang chỉnh và báo người dùng tải lại trước khi lưu. |
| 413 | Đoạn quá dài khi phải nhận dạng giọng nói ở endpoint transcript. Giới hạn nhận dạng là cấu hình riêng với giới hạn bài nghe 180 giây. |
| 502 / 503 | Dịch vụ transcript bên ngoài lỗi hoặc máy chủ chưa sẵn sàng thực hiện tác vụ. |

Khi nối API lưu bài, chuyển datasource bài nghe sang `/admin/lessons`, đọc `data` từ envelope và đưa tìm kiếm/phân trang về danh sách server. Bài mới gọi `POST`, rồi dùng ID server trả về cho route chỉnh sửa. Bài đã lưu gọi `PUT` và giữ revision mới sau mỗi lần lưu. Datasource cũ đang dùng `PUT /lessons/{id}` theo kiểu upsert và đọc JSON trực tiếp.
