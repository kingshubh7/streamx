#!/usr/bin/env bash
set -euo pipefail

# StreamX Telegram Backend — Termux Setup Script
# Safe to run from ~/storage/downloads/streamx-backend/ (automatically copies to ~/streamx-backend
# because shared Android storage does not support symlinks required by pnpm/npm).

SRC_DIR="$(cd "$(dirname "$0")" && pwd)"
APP_DIR="$HOME/streamx-backend"
NO_START=0
if [ "${1:-}" = "--no-start" ]; then
  NO_START=1
fi

echo "==> StreamX Backend Termux Setup"

if ! command -v node >/dev/null 2>&1; then
  echo "==> Installing nodejs..."
  pkg update -y
  pkg install -y nodejs
fi

if [ "$SRC_DIR" != "$APP_DIR" ]; then
  echo "==> Copying backend files to $APP_DIR ..."
  mkdir -p "$APP_DIR/public"
  cp "$SRC_DIR/package.json" "$APP_DIR/package.json"
  cp "$SRC_DIR/server.js" "$APP_DIR/server.js"
  cp "$SRC_DIR/public/index.html" "$APP_DIR/public/index.html"
  cp "$SRC_DIR/setup-termux.sh" "$APP_DIR/setup-termux.sh"
  [ -f "$SRC_DIR/README.md" ] && cp "$SRC_DIR/README.md" "$APP_DIR/README.md"
  chmod +x "$APP_DIR/setup-termux.sh"
fi

cd "$APP_DIR"

echo "==> Installing Node dependencies (telegram, big-integer)..."
if command -v pnpm >/dev/null 2>&1; then
  pnpm install --prod
elif command -v npm >/dev/null 2>&1; then
  npm install --omit=dev --no-audit --no-fund
else
  echo "ERROR: Neither pnpm nor npm found. Install nodejs-lts via: pkg install nodejs-lts"
  exit 1
fi

cat > "$HOME/start-streamx.sh" <<'EOF'
#!/usr/bin/env bash
cd "$HOME/streamx-backend" && exec node server.js
EOF
chmod +x "$HOME/start-streamx.sh"

echo ""
echo "==> Setup complete!"
echo "    Future start command:  bash ~/start-streamx.sh"
echo "    StreamX Server URL:    http://localhost:3490"
echo "    Telegram credentials:  saved securely in ~/.streamx-backend/config.json (0600)"
echo ""

if [ "$NO_START" = "0" ]; then
  echo "==> Starting server on http://127.0.0.1:3490 (Ctrl+C to stop)..."
  exec node "$APP_DIR/server.js"
fi
