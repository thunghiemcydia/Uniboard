# Uniboard- Bàn phím gõ tiếng Việt

Uniboard là bàn phím Android (IME) gõ tiếng Việt bằng **Telex** và **VNI**, có chế độ **English**, hàng số `1234567890`, trang ký tự `?123` và logo riêng. Bố cục thu gọn khi xoay ngang; lựa chọn Telex/VNI/English được giữ lại khi IME khởi động lại.

## Tính năng

- Telex và VNI; hỗ trợ dấu trước hoặc sau phụ âm cuối, ví dụ `tha61p`/`thap61` → `thấp`, `khong6` → `không`, `diem963` → `điểm`; Telex `z` bỏ dấu thanh, `w` đơn thành `ư`, lặp phím dấu thoát dấu; VNI `i33` → `i3`.
- English mode để gõ nguyên văn tiếng Anh, email và mã.
- Hàng số `1234567890`; trong VNI, nhấn giữ số để chèn chính chữ số đó.
- Trang ký tự đặc biệt; Shift một lần viết hoa một chữ rồi tắt, lần hai khóa viết hoa toàn bộ, lần ba tắt viết hoa.
- Tự viết hoa đầu trường chat/tin nhắn và sau `.`, `!`, `?` khi có khoảng trắng; tôn trọng kiểu ô nhập email, URL và mật khẩu.
- Chặn chạm bị che và cảnh báo khi Android gửi cờ touch-obscured cho IME.
- Trường số/điện thoại hiển thị bàn phím số riêng; giữ `?123` để mở bàn phím số tạm thời ở trường văn bản khai báo sai kiểu.
- Email, địa chỉ web và password được khai báo đúng nhận ký tự nguyên dạng; ô tìm kiếm vẫn hỗ trợ Telex/VNI.
- Giữ phím xóa để xóa liên tục.
- Giao diện thích ứng sáng/tối và bố cục ngang.

## Yêu cầu build

- Android Studio với Android Gradle Plugin 9.5.3.
- Android SDK Platform 37 và Build Tools.
- JDK 17 trở lên (JDK đi kèm Android Studio phù hợp).
- Gradle Wrapper tải Gradle 9.9.3 và kiểm tra SHA-256 của bản phân phối.

Mở thư mục gốc `Uniboard` trong Android Studio, chờ Gradle Sync, rồi dùng các lệnh dưới đây trong PowerShell.

## Build và cài bản debug

Từ thư mục gốc dự án:

```powershell
.\gradlew.bat assembleDebug
```

APK được tạo tại:

```text
app\build\outputs\apk\debug\app-debug.apk
```

## Kiểm tra mã nguồn

Chạy Android Lint và Detekt từ thư mục gốc dự án:

```powershell
.\gradlew.bat lintDebug detektDebug
```

Detekt dùng `2.0.0-alpha.7` để khớp với phiên bản Gradle/AGP của dự án. Báo cáo HTML, SARIF và XML nằm trong `app\build\reports\detekt\`. Ở giai đoạn tích hợp đầu, các cảnh báo quy ước/style được ghi vào báo cáo nhưng không làm hỏng build Android.

Cài lên thiết bị đang kết nối ADB:

```powershell
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

Sau khi cài, mở Uniboard → **Bật Uniboard** → bật bàn phím trong Android Settings → **Chọn Uniboard**. Trên Samsung, mục này nằm trong phần **General management → Keyboard list and default** (tên có thể hơi khác theo phiên bản One UI).

## Build bản release đã ký

Không đưa keystore hoặc mật khẩu vào repo. Tạo keystore ở một thư mục riêng ngoài dự án; giữ bản sao an toàn ngoại tuyến. Ví dụ PowerShell:

```powershell
New-Item -ItemType Directory -Force D:\AndroidKeys
keytool -genkeypair -v -keystore D:\AndroidKeys\uniboard-release.jks -keyalg RSA -keysize 4096 -validity 10000 -alias uniboard
```

`keytool` sẽ hỏi mật khẩu và thông tin chứng chỉ. Giữ nguyên keystore và alias cho các lần cập nhật tiếp theo; mất keystore có thể khiến bạn không ký được bản cập nhật cùng chữ ký.

Cấp thông tin ký cho phiên PowerShell hiện tại (các mật khẩu được hỏi thay vì ghi thẳng vào lệnh):

```powershell
$env:UNIBOARD_RELEASE_STORE_FILE = 'D:\AndroidKeys\uniboard-release.jks'
$env:UNIBOARD_RELEASE_KEY_ALIAS = 'uniboard'
$storeSecret = Read-Host 'Keystore password' -AsSecureString
$keySecret = Read-Host 'Key password' -AsSecureString
$env:UNIBOARD_RELEASE_STORE_PASSWORD = [System.Net.NetworkCredential]::new('', $storeSecret).Password
$env:UNIBOARD_RELEASE_KEY_PASSWORD = [System.Net.NetworkCredential]::new('', $keySecret).Password
.\gradlew.bat assembleRelease
```

Bản đã ký được tạo tại `app\build\outputs\apk\release\app-release.apk`. Nếu chưa đặt đủ bốn biến `UNIBOARD_RELEASE_*`, Gradle chỉ tạo `app-release-unsigned.apk`; APK unsigned không cài đặt/phát hành như bản release thông thường. Xóa mật khẩu khỏi môi trường sau build:

```powershell
'UNIBOARD_RELEASE_STORE_FILE','UNIBOARD_RELEASE_STORE_PASSWORD','UNIBOARD_RELEASE_KEY_ALIAS','UNIBOARD_RELEASE_KEY_PASSWORD' | ForEach-Object { Remove-Item "Env:\$_" -ErrorAction SilentlyContinue }
Remove-Variable storeSecret,keySecret -ErrorAction SilentlyContinue
```

Lấy SHA-256 fingerprint từ APK đã ký bằng `apksigner verify --print-certs`, rồi công bố fingerprint đó cùng bản phát hành để người dùng đối chiếu. Không phát hành APK debug.

## Quyền riêng tư

Âm thanh và rung khi nhấn phím đã tắt. Khi chạm phím, bàn phím hiện bong bóng ký tự tạm thời; bong bóng bị tắt trong trường password/PIN, số, email, URL, khi metadata không rõ hoặc app đặt `IME_FLAG_NO_PERSONALIZED_LEARNING`. Bong bóng được ẩn khi nhấc tay, hủy chạm hoặc cửa sổ bàn phím đóng. Không tích hợp quảng cáo, analytics hoặc SDK báo cáo lỗi; R8 loại bỏ các lệnh `android.util.Log` trong bản Release. Ứng dụng hiện không có tính năng lưu clipboard nên không xử lý `EXTRA_IS_SENSITIVE`.

Telex/VNI hoạt động trong các trường văn bản thường và tìm kiếm, kể cả trường chỉ đặt `IME_FLAG_NO_PERSONALIZED_LEARNING`. Variation email, web-email, URL, password và trường số/điện thoại nhận ký tự nguyên dạng. Cờ không cá nhân hóa tắt bong bóng, đánh dấu Accessibility và hiện nhãn riêng tư; cờ này không tắt ghép dấu vì Uniboard không học hoặc lưu lịch sử gõ.

Khi ghép dấu, Uniboard giữ tối đa 12 phím vừa gõ trong bộ đệm `CharArray` rồi cập nhật composing text; không đọc nội dung có sẵn trước con trỏ. Bộ đệm được ghi đè khi xóa, chốt từ hoặc đổi trường. Các `String` tạm tạo trong lúc chuyển đổi và bản sao bên trong editor/JVM không thể được xóa vật lý bảo đảm.

Ở password/PIN, ô số/điện thoại, email/URL và trường yêu cầu không cá nhân hóa, Android 14+ đánh dấu cây phím là dữ liệu Accessibility nhạy cảm để chỉ dịch vụ trợ năng được hệ thống công nhận là công cụ hỗ trợ mới tương tác được. Trên Android cũ hơn, cây phím bị ẩn khỏi Accessibility trong các trường này. Đây không ngăn service trợ năng độc hại đọc nội dung từ chính app đang nhập.

Nếu Android chuyển cờ touch-obscured tới IME, Uniboard chỉ chặn chạm và hiện cảnh báo giới hạn tần suất trong các trường nhạy cảm. Ở ô văn bản thường, các pop-up không cản chạm. Một overlay chặn hoàn toàn sự kiện trước khi Android gửi nó đến IME có thể không phát cảnh báo.

IME cần nhận phím để nhập văn bản. Uniboard không có lịch sử clipboard, từ điển cá nhân, đồng bộ đám mây hay ghi log nội dung phím; ứng dụng chỉ lưu lựa chọn chế độ gõ. Manifest tắt backup. Các dãy số dài, dãy số có số 0 và âm tiết không hợp quy tắc tiếng Việt được giữ nguyên trong VNI; giữ phím số để chèn số nguyên dạng.

Ứng dụng đích có thể khai báo sai kiểu ô nhập; IME không thể tự nhận biết password được che nhưng khai báo như văn bản thường. Luôn bật bàn phím hệ thống trong app ngân hàng/trình quản lý mật khẩu nếu bạn không muốn dùng IME bên thứ ba ở đó. `FLAG_SECURE` của Uniboard chỉ bảo vệ cửa sổ bàn phím, không che nội dung cửa sổ của ứng dụng đang nhập.

## Đưa mã nguồn lên GitHub

Giải nén ZIP và mở PowerShell tại thư mục gốc `Uniboard`. Tạo một repository GitHub trống (không khởi tạo sẵn README), sau đó chạy:

```powershell
git init
git add .
git status --short
git commit -m "Initial Uniboard Android app"
git branch -M main
git remote add origin https://github.com/your-user/your-repo.git
git push -u origin main
```

Thay `your-user` và `your-repo` bằng tên tài khoản và repository GitHub của bạn. Kiểm tra `git status --short` trước khi commit. `.gitignore` loại build outputs, APK, `local.properties` và keystore khỏi Git.

Workflow `Gradle wrapper validation` tự kiểm tra Wrapper khi có push hoặc pull request. Chưa có giấy phép mã nguồn trong repo; hãy chọn và thêm `LICENSE` trước khi cho phép người khác sử dụng/phân phối dự án.

## Cấu hình Android

- `applicationId` hiện giữ là `com.vi.keyboa` để tiếp tục cập nhật ứng dụng đã cài. `BIND_INPUT_METHOD` là quyền framework cấp độ `signature`, bắt buộc cho IME để chỉ hệ thống mới có thể bind vào service.
- `minSdk 26`, `targetSdk 37`.
- `versionCode`/`versionName` được đặt trong `app/build.gradle.kts`.






