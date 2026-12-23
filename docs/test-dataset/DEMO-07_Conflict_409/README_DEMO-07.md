# DEMO-07: Xung đột phiên bản đồng thời (409 Conflict)
- **Cách chạy:** Mở hồ sơ `DEMO-07` (dùng bản sao `Dataset_Bo1_Chuan`) trên 2 tab trình duyệt cùng lúc khi `version = 1`.
- **Thao tác:** Lưu ở Tab A trước (thành công, `version` lên 2), sau đó bấm lưu ở Tab B (vẫn gửi `expectedVersion = 1`).
- **Kỳ vọng:** API trả HTTP `409 Conflict`, Frontend hiện `VersionConflictBanner` và không ghi đè dữ liệu của Tab A.
