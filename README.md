# OTO MAIL 原生直連版（Android APK）

手機直接連公司信箱，不經 relay、不經託管後端：

- 收信：POP3 `otogarment.com:110`，SPA／NTLMv2 認證（邏輯移植自 oto-mailbox-apk 的 `server/ntlm.ts`、`server/pop3Client.ts`），只讀取、永遠不送 DELE，伺服器上的信不會被刪
- 寄信：SMTP `otogarment.com:587`，SPA／NTLMv2 認證
- 密碼：Android Keystore AES-GCM 加密後存在手機，登入一次就記住
- 背景通知：JobScheduler 每約 15 分鐘檢查新信（UIDL 比對），有新信跳通知；開機後自動恢復排程
- 功能：收件匣最新 30 封、讀信（純文字／HTML 轉文字）、附件下載到「下載」、回覆、寫信（收件者／副本）
- 已知限制（v0.1.0 測試版）：無搜尋、無寄件備份同步（POP3 本身沒有）、已讀狀態不回寫伺服器、附件寄送未做、HTML 信以文字呈現

## 建置

不用 Gradle：`./build.sh 0.1.0`（需要 JDK 17 + Android SDK platform 34 / build-tools 34，路徑預設 `~/workspace/tools/android-sdk`，可用 `ANDROID_SDK` 覆寫）。產出 `dist/OTO-MAIL-native-v0.1.0.apk`，debug 簽名（本機 keystore.jks，勿外流）。

## 安裝

把 APK 傳到手機開啟安裝（需允許「安裝不明來源應用程式」），開啟後輸入公司帳號密碼登入，允許通知權限即可。
