# TingTing CMS — API quản trị từ vựng

Base URL: `/api/v1/admin/vocab`. Dùng backend và database hiện có; không tạo kho từ vựng riêng.

## Chạy và cấp quyền

Java 21, PostgreSQL 17. Chạy `./mvnw spring-boot:run` với cấu hình database/JWT hiện có.
Flyway tự chạy migration **V26**; không sửa checksum các migration cũ. Các từ cũ giữ trạng thái `live`.

Đăng nhập qua `POST /api/v1/auth/login` như Mobile và gửi `Authorization: Bearer <accessToken>`.
Quản trị viên database cấp quyền cho tài khoản đã tồn tại bằng SQL (thay email bằng email thực tế):

```sql
INSERT INTO cms_user_roles (user_id, role)
SELECT id, 'EDITOR' FROM app_users WHERE email = 'editor@example.com'
ON CONFLICT DO NOTHING;
```

`ADMIN` và `EDITOR` đều được đọc/ghi từ vựng. Không tài khoản nào được tự động cấp quyền,
kể cả tài khoản demo. Tài khoản đăng ký qua Mobile không thể tự gán quyền.
Thu hồi bằng `DELETE FROM cms_user_roles WHERE user_id = ...` có hiệu lực ở request tiếp theo,
không cần chờ JWT hết hạn. Chưa bổ sung API quản lý quyền hay tài khoản CMS.
Cấu hình `CORS_ALLOWED_ORIGIN_PATTERNS` đúng domain CMS khi triển khai.

## Endpoints

| Method | Path | Chức năng |
| --- | --- | --- |
| GET | `/api/v1/admin/vocab` | Danh sách, tìm kiếm, lọc, phân trang |
| GET | `/api/v1/admin/vocab/{id}` | Chi tiết gồm ví dụ và chiết tự |
| POST | `/api/v1/admin/vocab` | Tạo từ; trả 201 và Location |
| PUT | `/api/v1/admin/vocab/{id}` | Thay toàn bộ nội dung; yêu cầu revision |
| PATCH | `/api/v1/admin/vocab/{id}/status` | Xuất bản hoặc chuyển về nháp; yêu cầu revision |

Bộ lọc GET: `q` (tìm chuỗi chữ Hán/pinyin/nghĩa, tối đa 200 ký tự), `hskLevel` (1–9),
`status` (`draft`/`live`), `page` (từ 0), `size` (1–100, mặc định 50).
Thứ tự: HSK, `order_in_level` tăng dần (null cuối), khóa từ tăng dần.

```http
GET /api/v1/admin/vocab?q=你好&hskLevel=1&status=live&page=0&size=50
Authorization: Bearer <accessToken>
```

API sử dụng envelope chung của backend: `code`, `httpStatus`, `message`, `data`, `traceId`.
Danh sách nằm trong `data.items`; metadata là `data.page`, `size`, `totalItems`, `totalPages`.
Chi tiết/tạo/sửa trả một từ trong `data`.

## Payload tạo từ

```json
{
  "hanzi": "学习中文",
  "pinyin": "xuéxí Zhōngwén",
  "meaning_vi": "học tiếng Trung",
  "part_of_speech": "Cụm từ",
  "short_note": "Dùng khi nói về việc học ngôn ngữ",
  "hsk_level": 1,
  "order_in_level": null,
  "status": "draft",
  "audio_url": "",
  "han_viet_meaning": "học tập Trung văn",
  "characters": [
    {
      "char": "学",
      "han_viet": "học",
      "meaning": "học",
      "components": [{"char": "子", "name": "tử", "meaning": "con"}],
      "mnemonic": "Gợi nhớ chữ học"
    }
  ],
  "examples": [
    {
      "hanzi": "我学习中文。",
      "pinyin": "Wǒ xuéxí Zhōngwén.",
      "meaning_vi": "Tôi học tiếng Trung.",
      "note": ""
    }
  ]
}
```

Các chuỗi không dùng gửi `""`, danh sách không có gửi `[]`; các trường như ví dụ ở trên
là bắt buộc, trừ `order_in_level` có thể null. Khi tạo mới không gửi `id`/`revision`.
Backend sinh UUID `id`; phản hồi có `revision` (lần đầu là 1).
Khi PUT gửi đầy đủ payload và thêm `revision` từ lần đọc gần nhất.

```json
{"status": "live", "revision": 1}
```

Payload trên dùng cho PATCH status. Phản hồi có revision mới; frontend phải lưu lại.
Hai editor lưu cùng revision: lần đầu thành công, lần sau trả 409, cần tải lại.

## Quy tắc dữ liệu

- Nháp cần chữ Hán; pinyin và nghĩa được để trống. Xuất bản cần pinyin không chứa số thanh 1–5 và nghĩa tiếng Việt.
- Không tạo hoặc đổi chữ Hán thành từ đã tồn tại trong cùng syllabus. Từ seed cũ giữ nguyên vẫn sửa được nếu dữ liệu lịch sử có đồng âm/trùng chữ.
- Dùng `app.hsk.syllabus` hiện tại, không nhận syllabus tùy ý từ client.
- HSK hỗ trợ 1–9 theo backend. CMS hiện giới hạn 1–6; cần mở rộng schema/UI nếu quản lý 7–9.
- `hsk_level` không đổi sau khi tạo: cấp và `entry_number` là khóa của tiến độ Mobile.
  `order_in_level` chỉ là thứ tự hiển thị riêng, có thể đổi hoặc để null; không đổi ID/tiến độ học.
- Không xóa cứng từ; dùng `draft` để ẩn. Không mất ví dụ hoặc tiến độ học khi ẩn.
- Mobile chỉ đọc từ `live`: danh sách, chi tiết, tổng số, flashcards, từ hôm nay, luyện thanh điệu.
  API ghi tiến độ từ bản nháp trả 404; tiến độ đã có được giữ lại để dùng khi xuất bản lại.
- Audio chỉ nhận URL HTTPS hoặc đường dẫn `/audio/...`; API lưu đường dẫn, không upload hoặc tải URL về server.
- Thay chữ Hán/pinyin/audio sẽ bỏ metadata câu hỏi luyện thanh điệu cũ để tránh phát câu hỏi sai.
- Chiết tự được lưu theo từng từ và trả trong API CMS; API chiết tự Mobile hiện tại không đổi.

## Tích hợp TingTingCms

Chưa thay mã nguồn frontend trong thay đổi này. `VocabRemoteDataSource` hiện dùng PUT upsert,
trả mảng trực tiếp và bỏ revision, nên chỉ đổi `.env` là chưa đủ:

1. Đặt API base URL thành `http://localhost:8081/api/v1/admin` (production dùng HTTPS).
2. Gắn Bearer token; xử lý 401 qua luồng đăng nhập/refresh hiện có và 403 khi không có quyền.
3. GET `/vocab` đọc `response.data.data.items`; dùng metadata để tải các trang (không chỉ 50 từ đầu).
4. GET chi tiết/POST/PUT/PATCH đọc `response.data.data` trước khi chạy Zod schema.
5. Thêm `revision` vào DTO, domain model và mapper; giữ nó qua thao tác chỉnh sửa.
6. Tạo mới dùng POST và dùng ID server trả về; sửa dùng PUT kèm revision. Không dùng ID local giả để PUT tạo mới.
7. Khóa lựa chọn cấp HSK sau khi đã lưu; cho phép đổi thứ tự hiển thị.
8. Báo lỗi 409 khi trùng từ hoặc revision cũ. Lấy thông báo từ envelope `message`.

## Kiểm thử

```bash
./mvnw test
```

Các test `*DatabaseTest` cần Docker (Testcontainers PostgreSQL 17).
`CmsVocabularyDatabaseTest` bao phủ quyền và thu hồi quyền, round trip các trường,
bộ lọc/phân trang, xuất bản/ẩn và giữ tiến độ, chống trùng/ghi đè, validation và giữ khóa từ seed.
