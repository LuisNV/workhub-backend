-- Tài khoản demo local cần email đã xác thực để đăng nhập.
UPDATE app_users SET email_verified = TRUE
WHERE id = 1 AND email = 'thanh.nguyen@example.com' AND phone = '0901234567';
