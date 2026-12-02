# Triển khai Workhub và TingTingCms

Workhub chạy trên Render và TingTingCms chạy trên Cloudflare Pages. Workhub cần một PostgreSQL riêng để lưu tài khoản, nội dung, tệp bài nghe và tiến độ.

## Workhub trên Render

Dùng **New → Blueprint** và chọn repo `LuisNV/workhub-backend`, nhánh triển khai và file `render.yaml` ở thư mục gốc. Blueprint tạo web service Docker gói Free, dùng health check `/actuator/health` và tạo khóa JWT trên Render. Image cài FFmpeg, ffprobe, yt-dlp và Node để phục vụ transcript.

Điền các biến Render yêu cầu:

| Biến | Giá trị |
| --- | --- |
| `DB_URL` | JDBC URL của PostgreSQL, ví dụ `jdbc:postgresql://DB_HOST:5432/DB_NAME?sslmode=require` nếu nhà cung cấp yêu cầu TLS. |
| `DB_USERNAME`, `DB_PASSWORD` | Tài khoản của PostgreSQL. Giữ mật khẩu trong cấu hình bí mật trên Render. |
| `CORS_ALLOWED_ORIGIN_PATTERNS` | Origin HTTPS chính xác của Cloudflare Pages, ví dụ `https://tingting-cms.pages.dev`. Dùng URL thực tế sau khi Pages cấp tên miền. |

Flyway tự áp dụng migration khi khởi động. Triển khai này dùng cấu hình mặc định của ứng dụng và không nạp tài khoản demo local. Nếu cần đăng ký qua email, cấu hình dịch vụ SMTP phù hợp với mạng outbound của gói Render rồi bật `MAIL_ENABLED`. Khi cần transcript từ dịch vụ AI, thêm `GROQ_API_KEY` và `GEMINI_API_KEY` trên Render. Có thể cấu hình Cloudinary riêng cho avatar.

Sau khi Render hiện trạng thái Live, dùng URL đã cấp để kiểm tra:

```bash
curl -fsS 'https://<render-host>/actuator/health'
```

Render PostgreSQL gói miễn phí có thời hạn. Dùng cơ sở dữ liệu phù hợp với thời gian cần lưu dữ liệu, và kiểm tra điều kiện của gói trước khi dùng cho tài khoản thật. Blueprint này cho phép kết nối PostgreSQL do bạn chọn. [Render Free services](https://render.com/docs/free)

## TingTingCms trên Cloudflare Pages

Trong Cloudflare, vào **Workers & Pages → Create application → Pages → Connect to Git**, kết nối repo `LuisNV/TingTingCms` và chọn nhánh triển khai.

| Cấu hình | Giá trị |
| --- | --- |
| Framework preset | Vite hoặc None |
| Build command | `npm run build` |
| Build output directory | `dist` |
| Build variable `VITE_API_URL` | URL Render thực tế kèm `/api/v1`, ví dụ `https://<render-host>/api/v1` |

Cloudflare Pages cài dependency từ lockfile và dùng Node 22 theo `.node-version`. Vite đọc `VITE_API_URL` lúc build, nên cần chạy build mới nếu đổi URL. Sau khi Pages cấp hostname, cập nhật `CORS_ALLOWED_ORIGIN_PATTERNS` trên Render và kiểm tra lại đăng nhập CMS. Vai trò `ADMIN` hoặc `EDITOR` cấp qua `cms_user_roles` cho tài khoản Workhub đã tạo.

Cho mobile dùng cùng URL Render kèm `/api/v1`. [Cloudflare Pages Git integration](https://developers.cloudflare.com/pages/configuration/git-integration/)
