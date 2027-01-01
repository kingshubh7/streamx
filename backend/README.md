# StreamX Telegram Backend (Termux Ready)

Fresh Node.js + GramJS (`telegram`) MTProto streaming backend built to match the **StreamX `v1.7+` Android APK** API contract (compatible with `v2.2`):
- Default URL: `http://localhost:3490`
- `GET /api/health` — status check
- `GET /api/user/extras?chatId=<id>&kind=<audio|subtitle>` — Telegram audio/subtitle track picker (`x-access-token` or `?token=`)
- `GET|HEAD /api/stream/:chatId/:msgId` — zero-download HTTP `Range` (`206 Partial Content`) MTProto streaming for LibVLC seeking
- Dark AMOLED web UI calling `AndroidBridge.playNativeQueue()` and `AndroidBridge.openHub()`

## Setup in Separate Termux App (from Phone Download Folder)

1. Save **`streamx-backend.zip`** into your phone's **`Download`** folder.
2. Open **Termux** and run:
   ```bash
   termux-setup-storage
   pkg install -y unzip nodejs
   unzip -o ~/storage/downloads/streamx-backend.zip -d ~/
   bash ~/streamx-backend/setup-termux.sh
   ```
   *(If you already unzipped it inside `Download/`, just run `bash ~/storage/downloads/streamx-backend/setup-termux.sh` — it automatically copies files into `~/streamx-backend/` so `pnpm`/`npm` symlinks work cleanly.)*
3. Get your free **API ID** & **API Hash** from https://my.telegram.org (**API development tools**).
4. Open **StreamX** → **TG** tab → tap **Open Telegram Streams** → login with your API ID, API Hash, phone number, OTP (and 2FA password if enabled).
5. Next time you want to start the server in Termux, just run:
   ```bash
   bash ~/start-streamx.sh
   ```

## Security & Env Vars
- Session & random `accessToken` are stored only in `~/.streamx-backend/config.json` (`chmod 600`), never inside `/sdcard/Download`.
- Default bind is `127.0.0.1:3490` (phone-local only). Optional env vars: `PORT=3490`, `HOST=0.0.0.0` (prints the access token in Termux for LAN access).
