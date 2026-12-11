# VocabLens ranking

Backend Python 3.13 chạy trên Cloud Functions (`asia-southeast1`), lưu bảng xếp hạng trong Cloud Firestore. Android tuân thủ MVVM + Clean Architecture; các use case và repository interface nằm trong `domain`, Firebase/Room/WorkManager nằm trong `data`.

Backend tách `domain/` (model, validation, quy tắc XP), `application/` (use case và interface ledger), `data/` (Firestore transaction). `main.py` nhận callable và ánh xạ lỗi nghiệp vụ sang lỗi Firebase. Tên callable `submitFlashcardSession`, request/response và dữ liệu Firestore giữ nguyên để tương thích Android.

`data/callable_codec.py` giải mã protobuf `Int64Value`/`UInt64Value` mà Firebase Android SDK dùng cho Kotlin `Long`, trước khi kiểm tra nghiệp vụ. Thời gian từ Android được chuẩn hóa về số nguyên như client web; giới hạn và luật XP vẫn được giữ nguyên.

## Luồng XP

1. Khi hoàn thành flashcard, Android lưu XP cá nhân và bản ghi `xp_sync` trong cùng transaction Room.
2. WorkManager gửi các phiên chờ theo thứ tự thời gian khi có mạng và đúng tài khoản đăng nhập. Đăng nhập, hoàn thành phiên hoặc nút đồng bộ đều có thể lên lịch gửi. Mỗi work request chạy tối đa 3 lần (1 lần đầu + tối đa 2 lần thử lại), chỉ tự retry lỗi mạng/dịch vụ tạm thời. Lỗi đăng nhập, thiếu quyền, sai endpoint hoặc lỗi không rõ nguyên nhân dừng worker; các phiên vẫn PENDING để thử lại sau khi sửa nguyên nhân.
3. Callable `submitFlashcardSession` lấy UID từ Firebase Auth; `ownerId` trong request chỉ để đối chiếu chủ hàng đợi khi đổi tài khoản. Client không được gửi số XP.
4. Server kiểm tra phiên/review, tự tính 5 XP/thẻ và ghi biên nhận + tổng XP trong transaction. Một `sessionId` chỉ cộng một lần; retry dữ liệu khác bị từ chối. Các phiên trùng thời gian của cùng user bị từ chối, kể cả phiên được gửi từ thiết bị khác.
5. Android lắng nghe top 50 và tổng XP của chính mình chỉ khi màn hình ranking ở trạng thái RESUMED. Pause, chạy nền hoặc rời màn hình sẽ hủy listener; resume chỉ nối lại listener, không tự lên lịch đồng bộ mới. Nút đồng bộ được giới hạn một lần mỗi 5 giây và không tạo lại listener đang hoạt động tốt. Cùng XP thì cùng hạng (1, 1, 3); thứ tự trong nhóm đồng điểm ổn định theo UID.

`leaderboard/{uid}` chỉ chứa `userId`, `displayName`, `totalXp`, `updatedAt`, không chứa email. Tên được lấy từ Firebase Auth. Biên nhận `xpAccounts/{uid}/sessions/{sessionId}` chỉ backend truy cập, lưu hash thay vì toàn bộ từ đã học.

XP cũ vẫn giữ trong Room cho thống kê cá nhân, không được tự động chuyển lên ranking. Migration 1 → 2 chỉ thêm outbox. XP ranking là tổng đã được server chấp nhận, có thể khác tổng XP cá nhân.

## Chạy kiểm thử trên máy

Cần Python 3.13, Node.js để chạy Firebase CLI, JDK 21+ và Android SDK. Backend deploy chỉ dùng Python; `tools/firebase/package.json` chứa dev tooling và test client JavaScript để kiểm tra callable/Firestore Rules qua SDK thực. Các lệnh sau chạy từ thư mục gốc `D:\LTDD`:

```powershell
py -3.13 -m venv functions/venv
.\functions\venv\Scripts\python.exe -m pip install -r functions/requirements.txt
npm.cmd --prefix tools/firebase ci
# Chạy unit test Python từ thư mục functions:
Push-Location functions
.\venv\Scripts\python.exe -m unittest discover -s tests -v
Pop-Location
npm.cmd --prefix tools/firebase run test:emulator
.\gradlew.bat testDebugUnitTest
# Có Android emulator hoặc thiết bị kết nối:
.\gradlew.bat connectedDebugAndroidTest
```

Nếu Java trên PATH cũ, đặt JAVA_HOME cho terminal hiện tại tới JDK 21+ trước khi chạy Firebase Emulator.

Không bắt buộc activate virtualenv trong PowerShell: gọi trực tiếp `venv\Scripts\python.exe` như trên. Trên Linux/macOS, dùng `python3.13 -m venv functions/venv` và `functions/venv/bin/python`.

`test:emulator` tự khởi động/dừng Auth, Functions, Firestore bằng project giả `demo-vocablens`. Test kiểm tra xác thực, đổi chủ phiên, gửi đồng thời/retry, phiên trùng thời gian, dữ liệu sai, Security Rules và cập nhật realtime.

Test client còn gửi timestamp dưới dạng protobuf Long của Android. Mỗi test tạo user riêng và chỉ dọn dữ liệu của user đó; không xóa toàn bộ Firestore Emulator.

## Chạy app với Firebase Emulator

Terminal 1, ở thư mục gốc:

```powershell
npm.cmd --prefix tools/firebase run emulators
```

Terminal 2, với Android emulator đang chạy:

```powershell
.\gradlew.bat installDebug "-PfirebaseEmulatorHost=10.0.2.2"
```

Mở VocabLens, đăng ký tài khoản thử, lưu từ rồi hoàn thành lượt ôn. Từ Trang chủ chọn **Bảng xếp hạng**. Để thử nhiều user, đăng xuất và đăng ký tài khoản khác.

Debug build có `firebaseEmulatorHost` sử dụng Firebase app riêng và project `demo-vocablens`, tách cache đăng nhập khỏi production. Production/release không kết nối emulator. Nếu chạy trên điện thoại thật qua USB, dùng `adb reverse tcp:9099 tcp:9099`, tương tự cho 8080 và 5001, rồi build với `-PfirebaseEmulatorHost=127.0.0.1`.

Kết thúc thử nghiệm, build lại không có `-PfirebaseEmulatorHost` để dùng Firebase thật. Emulator mặc định không lưu dữ liệu khi dừng; các phiên còn chờ của user thử không ảnh hưởng tài khoản thật.

## Deploy sau khi bật Blaze

Project thật: `vocalens-3c76f`; database `(default)` đã được tạo ở Singapore. Chưa cần tạo collection thủ công.

```powershell
# Chạy từ tools/firebase để dùng CLI được khóa phiên bản trong package-lock:
cd tools/firebase
npx.cmd firebase login
npx.cmd firebase projects:list
npm.cmd run deploy
```

Kiểm tra project trước khi deploy. Lệnh triển khai callable, Firestore Rules và index; cần quyền tương ứng trên project và gói Blaze. Chờ index của leaderboard hoàn thành trước khi dùng ranking. Chạy app build bình thường để kết nối production.

Deploy rules sẽ thay rules mặc định chặn toàn bộ bằng rules trong repository. Nếu project đã có rules cho tính năng khác, hợp nhất trước khi deploy. Backend này chỉ đọc/ghi `leaderboard` và `xpAccounts`.

## Giới hạn và vận hành

- Payload một phiên: 1–5000 từ khác nhau, rating hợp lệ, thời gian tăng hợp lệ, phiên tối đa 24 giờ, không quá 5 phút trong tương lai. Server chấp nhận phiên offline cũ nếu không chồng lên phiên đã nhận. Giờ thiết bị sai hoặc phiên không hợp lệ có thể bị từ chối.
- Phiên bị từ chối vĩnh viễn hiển thị trong màn ranking; lỗi kết nối giữ PENDING để WorkManager thử lại trong giới hạn trên. Hết số lần tự thử, người dùng có thể chọn đồng bộ sau khi kết nối/cấu hình đã được sửa. Không tự xóa phiên chưa gửi hoặc cộng lại XP cá nhân sau khi server trả kết quả.
- Backend xác minh cấu trúc/tính nhất quán và chống cộng trùng, chưa chứng minh người dùng thực sự học. Flashcard là tự đánh giá; client bị sửa vẫn có thể tạo các phiên giả hợp lệ. Trước khi dùng XP cho phần thưởng có giá trị, cần cơ chế phiên do server cấp, hạn mức và kiểm tra lạm dụng.
- App Check chưa bật cưỡng chế (`enforce_app_check=False`) để chưa chặn app hiện tại. Trước khi public, cấu hình Play Integrity/App Check cho Android rồi bật enforcement và kiểm thử lại.
- Giới hạn 5 function instances giúp kiểm soát tải, không phải hạn mức chi phí. Theo dõi usage và đặt cảnh báo ngân sách khi bật Blaze.
- Tên ranking hiện là tên trong Auth; chỉnh tên chỉ ở hồ sơ Room không cập nhật tên Auth. Ranking chưa có mùa/tuần/tháng hoặc thứ hạng chính xác ngoài top 50.
- Thư viện backend Python được khai báo trong `requirements.txt`; npm chỉ dùng cho dev tooling/emulator, không được deploy cùng Python function.

Tài liệu: [Callable Functions](https://firebase.google.com/docs/functions/callable), [Firestore listeners](https://firebase.google.com/docs/firestore/query-data/listen), [Emulator Suite](https://firebase.google.com/docs/emulator-suite).

## Đồng bộ thư viện cá nhân (Room ↔ Firestore)

Từ vựng và bộ sưu tập đồng bộ trực tiếp bằng Firestore SDK, không gọi Python Cloud Functions. Dữ liệu nằm dưới `users/{uid}/vocabulary/{wordId}`, `users/{uid}/collections/{collectionId}` và `users/{uid}/items/{membershipId}`. Membership lưu phẳng để tải thay đổi theo timestamp mà không phải đọc từng bộ sưu tập. Rules chỉ cho chủ UID truy cập, kiểm tra payload và không cho client ghi XP.

Room nâng từ version 2 lên 3 bằng migration giữ dữ liệu cũ. `LibrarySyncSchema` cài SQLite triggers trong callback `onOpen`: mọi tạo/sửa/xóa thư viện và xóa lan qua foreign key đều ghi `library_sync_queue` cùng transaction. Đọc dữ liệu từ cloud được bọc transaction với cờ `importing`, tránh đưa chính dữ liệu tải về vào hàng đợi. Khi tạo Room database trong test, thêm `.addCallback(LibrarySyncSchema)` để kiểm tra cơ chế này.

WorkManager chạy khi đăng nhập, có thay đổi local (gom sự kiện trong 750 ms), hoặc bấm **Đồng bộ** ở màn từ vựng/bộ sưu tập. Không có polling định kỳ hoặc listener Firestore chạy nền. Tự retry tối đa 2 lần với lỗi Firestore tạm thời; lỗi quyền/cấu hình giữ hàng đợi để người dùng thử lại sau. Đăng xuất hủy work; worker kiểm tra UID trước mỗi giai đoạn. Gửi xong mới xác nhận đúng sequence, nên thay đổi local mới phát sinh trong lúc gửi không bị xóa nhầm.

Lần đầu tự đưa thư viện cũ vào hàng đợi. Sau đó gom thay đổi theo document, ghi batch tối đa 100 bản ghi, tải tăng dần theo `serverUpdatedAt` do server cấp, phân trang 100 bản ghi. Tải lặp mốc timestamp cuối để không bỏ qua bản ghi có cùng thời gian. Dấu xóa (`deleted: true`) được giữ trên cloud để truyền việc xóa sang thiết bị khác, không tự dọn bằng TTL. Đồng bộ vẫn sử dụng lượt đọc/ghi Firestore; mỗi lần yêu cầu có thể đọc lại các bản ghi tại mốc cuối, dù không có dữ liệu mới.

Với từ vựng và bộ sưu tập, thao tác local đang chờ được gửi trước và bản ghi được server nhận sau cùng thắng. Xóa từ đang có lượt ôn hoạt động sẽ được hoãn bởi ràng buộc Room. Hoàn thành lượt ôn rồi bấm **Đồng bộ** lại.

Lịch ôn dùng collection `users/{uid}/reviewSchedules/{wordId}`. Room v5 lưu thêm thời điểm đánh giá tạo lịch và đưa lịch đã có vào hàng đợi ở lần đồng bộ đầu. Mỗi lần đổi lịch, Room lưu kết quả và ghi hàng đợi trong cùng giao dịch. Khi tải về, app áp dụng lịch sau khi đã đồng bộ từ vựng. Lịch sử đánh giá, tiến độ bài học, profile và XP cá nhân cũ nằm ngoài phạm vi của luồng này.

Giao dịch Firestore giữ lịch của lượt đánh giá mới hơn. Nếu hai lượt có cùng thời điểm, app chọn ngày đến hạn sớm hơn. Mỗi lịch gắn với lần lưu từ qua `wordSavedAt`. Xóa rồi lưu lại từ tạo một lần lưu mới, giúp lịch cũ từ thiết bị ngoại tuyến không gắn vào từ vừa lưu lại. Thời điểm server nhận bản ghi dùng để tải thay đổi theo từng đợt.

Chạy test Rules riêng (dừng Emulator đang chạy ở các port tương ứng trước khi dùng):

```powershell
cd D:\LTDD\tools\firebase
npm.cmd run test:library
```

Test Android hai database giả lập hai thiết bị (cần Android emulator đang chạy):

```powershell
# Terminal 1, từ D:\LTDD: chỉ khởi động dịch vụ local cần cho thư viện
.\tools\firebase\node_modules\.bin\firebase.cmd emulators:start --project demo-vocablens --only auth,firestore
# Terminal 2, từ D:\LTDD:
.\gradlew.bat testDebugUnitTest connectedDebugAndroidTest "-PfirebaseEmulatorHost=10.0.2.2" "-Pandroid.testInstrumentationRunnerArguments.class=com.luudev.vocalens.data.remote.LibrarySyncEmulatorTest,com.luudev.vocalens.data.local.LibraryOutboxTest,com.luudev.vocalens.data.local.XpMigrationTest"
```

Test dùng project giả `demo-vocablens`; không truy cập Firebase production. Bao phủ dữ liệu cũ chưa có outbox, >100 từ, khôi phục sang Room mới, đổi tên, sửa cùng document từ hai máy, xóa/cascade, đổi tài khoản, rollback transaction và xác nhận sequence cũ.

Sau khi kiểm thử ổn, để dùng production cần cập nhật app và deploy **Firestore Rules** đã sửa. Không cần deploy Python functions cho tính năng thư viện. Chỉ chạy lệnh dưới khi đã chủ động quyết định triển khai:

```powershell
cd D:\LTDD\tools\firebase
npx.cmd firebase deploy --only firestore:rules --project vocalens-3c76f
```

## Danh mục video và podcast

Admin tải MP4 hoặc M4A lên Cloudinary, sau đó quản lý thông tin bài trong Cloud Firestore. Để mở danh mục trên production, tạo hai document trong collection `lessons` theo dữ liệu trong [`practice-lessons.json`](../app/src/main/assets/practice-lessons.json), rồi triển khai Firestore Rules bằng lệnh ở trên. Dùng trường `id` trong mỗi mục mẫu làm ID document.

Thêm bài bằng URL HTTPS phát trực tiếp trong `mediaUrl`. `title` và `category` lưu bằng tiếng Anh. Đặt `mediaType` là `VIDEO` hoặc `PODCAST`, `durationSeconds` là số nguyên dương, và `published` là boolean. `publishedAt` là timestamp dạng số mili giây dùng để sắp xếp. Giữ nguyên ID khi chỉnh tên hoặc cập nhật URL để người học có thể tiếp tục từ vị trí đã lưu.

Đặt `published` thành `false` để ẩn bài sau khi app tải lại danh mục. App dùng bản mẫu hoặc danh mục đã lưu trong Room khi Firestore chưa truy cập được. Tiến độ phát được lưu trong Room theo tài khoản và bài học. Cloudinary phục vụ file media nên luồng này dùng Cloud Firestore cho danh mục và Firebase Auth cho quyền đọc.

Để chạy `PracticePlaybackSmokeTest`, thêm hai document mẫu vào Firestore Emulator của project `demo-vocablens`, rồi chạy kiểm thử Android với `-PfirebaseEmulatorHost=10.0.2.2` và `-Pandroid.testInstrumentationRunnerArguments.practiceMediaSmoke=true`. Android Emulator cần kết nối được Cloudinary để phát hai file thật.
