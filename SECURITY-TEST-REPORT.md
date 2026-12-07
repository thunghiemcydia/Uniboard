# Uniboard — rà soát bảo mật (bản lưu trữ)

Ngày: 26/11/2026 · Bản mã: 1.25 (`versionCode` 26)

> Báo cáo này chỉ áp dụng cho mã 1.25. Không dùng nó làm kết quả rà soát cho các phiên bản mới hơn; thay đổi popup/Accessibility ở 1.28 chưa được kiểm thử trên thiết bị thật.

Phạm vi: rà soát tĩnh mã nguồn và build Release cục bộ. Không phải kiểm thử xâm nhập độc lập; không chạy emulator hoặc Samsung S25 trong lần rà soát này.

## Đã xử lý

- Ghép dấu không chạy trong variation password, email, web-email, URI/URL và trường số/điện thoại. Ô tìm kiếm khai báo là văn bản vẫn hỗ trợ Telex/VNI.
- VNI giữ nguyên dãy có số `0` và dãy liên tiếp gồm các số dấu `1`–`5`; một phím dấu chỉ được áp dụng khi phần trước khớp cấu trúc âm tiết tiếng Việt cơ bản. Giữ phím số vẫn chèn số nguyên dạng.
- Chuỗi có chữ hoa ở giữa như `iPhone`, `GitHub`, `AbC123` được chuyển nguyên dạng thay vì đổi hoa/thường.
- Telex lặp phím dấu có thể thoát dấu; `z` bỏ dấu thanh. Enter tôn trọng `IME_FLAG_NO_ENTER_ACTION`.
- Bộ đệm phím đang soạn là `CharArray` tối đa 12 ký tự, được ghi đè khi dọn; IME không gọi `getTextBeforeCursor()` hoặc `getExtractedText()` để đọc nội dung cũ. Các `String` tạm và bản sao do runtime/editor tạo vẫn không thể xóa vật lý được bảo đảm.
- Bộ đệm cursor-selection có giới hạn kích thước. Việc đồng bộ selection vẫn cần kiểm thử động trong WebView/editor chậm.
- Ẩn cây phím khỏi Accessibility trong trường literal-only. TalkBack không thể đọc phím ở các trường đó; service trợ năng độc hại vẫn có thể đọc nội dung mà app nhập liệu tự phơi bày.
- Khi Android gửi cờ touch-obscured, chặn thao tác và hiện cảnh báo giới hạn tần suất. Overlay chặn sự kiện hoàn toàn trước khi IME nhận được có thể không cảnh báo.
- `.gitignore` bổ sung đuôi keystore và `.env`; GitHub Actions tham chiếu commit SHA; Gradle Wrapper dùng Gradle 8.7 stable và có checksum distribution.

## Kết quả build

- `assembleRelease` và `lintVitalRelease`: thành công trên môi trường build cục bộ.
- Không có unit test tự động cho bộ chuyển đổi; không chạy kiểm thử runtime trong lần này.
- APK được cấu hình ký bằng chứng thư hiện có RSA-2048 với APK Signature Scheme v2 và v3; không bật v3.1. Fingerprint chứng thư SHA-256: `60:5D:DC:B3:87:97:A3:81:FD:5F:34:AF:42:A3:7A:A7:23:87:39:7F:2A:81:FA:A7:69:B1:6E:B3:9B:A5:AD:EF`.
- Giữ nguyên keystore hiện tại để cài bản cập nhật. Tạo khóa mới sẽ làm APK không cập nhật đè được nếu chưa có kế hoạch xoay khóa Android phù hợp.

## Rủi ro còn lại

1. IME được chọn luôn nhận các phím người dùng gõ. Uniboard không có quyền Internet, lịch sử phím/clipboard, analytics hoặc log nội dung phím, nhưng không thể bảo vệ khỏi thiết bị root, instrumentation như Xposed/Frida, hay IME khác độc hại được chọn.
2. Nếu app khai báo password sai thành ô văn bản thường, Android không cung cấp cho IME tín hiệu chắc chắn để nhận biết. Khi đó Uniboard vẫn xử lý các phím mới gõ theo chính sách văn bản; không đọc nội dung cũ của ô.
3. `FLAG_SECURE` che cửa sổ IME khỏi ảnh chụp/quay màn hình ở những ROM hỗ trợ; không chặn AccessibilityService hoặc overlay độc hại.
4. Bộ nhận diện âm tiết VNI là heuristic. Chuỗi định danh trùng cấu trúc một âm tiết tiếng Việt vẫn có thể mơ hồ; dãy số dài và ký tự số gõ giữ được nguyên dạng.
5. Touch filter chỉ phát cảnh báo nếu sự kiện có cờ che phủ được giao đến cửa sổ IME. Android có thể chặn sự kiện trước đó mà không thông báo cho bàn phím.
6. Ẩn cây phím khỏi Accessibility trong trường literal-only làm giảm hỗ trợ TalkBack tại các trường đó; đây là đánh đổi bảo mật/khả năng truy cập.
7. Chưa kiểm thử thực tế trên Shopee, WebView, app ngân hàng hoặc Samsung S25. Cần kiểm tra tốc độ gõ, dấu VNI trước/sau phụ âm cuối, Enter nhiều dòng và TalkBack trước khi phát hành rộng.

Tên preference file `vietkey_settings` được giữ có chủ đích để bảo toàn chế độ gõ đã lưu từ bản cũ; nhãn ứng dụng hiện là `Uniboard- Bàn phím gõ tiếng Việt`.
