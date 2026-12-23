#!/usr/bin/env bash
set -euo pipefail

# SignalBoost AI — Production deployment script for signal.mosin.uz (OVHcloud VPS)
APP_DIR="${APP_DIR:-/opt/signal-boost}"
REPO_URL="${REPO_URL:-https://github.com/qurons/signal-boost.git}"
BRANCH="${BRANCH:-main}"

if ! command -v docker >/dev/null 2>&1; then
  echo "[1/4] Installing Docker Engine..."
  curl -fsSL https://get.docker.com | sh
fi

if [ ! -d "$APP_DIR/.git" ]; then
  echo "[2/4] Cloning repository into $APP_DIR..."
  mkdir -p "$(dirname "$APP_DIR")"
  git clone --branch "$BRANCH" "$REPO_URL" "$APP_DIR"
else
  echo "[2/4] Updating repository in $APP_DIR..."
  git -C "$APP_DIR" fetch origin "$BRANCH"
  git -C "$APP_DIR" checkout "$BRANCH"
  git -C "$APP_DIR" pull --ff-only origin "$BRANCH"
fi

ENV_FILE="$APP_DIR/deploy/.env"
if [ ! -f "$ENV_FILE" ]; then
  echo "[3/4] Generating $ENV_FILE with strong random POSTGRES_PASSWORD..."
  PG_PASS="$(openssl rand -hex 24)"
  cat > "$ENV_FILE" <<EOF
POSTGRES_DB=signalboost
POSTGRES_USER=signalboost
POSTGRES_PASSWORD=${PG_PASS}
SIGNALBOOST_AI_ENABLED=true
GEMINI_API_KEY=
GEMINI_MODEL_ID=gemini-2.5-flash
EOF
  chmod 600 "$ENV_FILE"
fi

echo "[4/4] Building and starting PostgreSQL + Spring Boot backend + Caddy TLS..."
docker compose --env-file "$ENV_FILE" -f "$APP_DIR/deploy/docker-compose.prod.yml" up -d --build

echo "Waiting for https://signal.mosin.uz/health ..."
for i in $(seq 1 30); do
  if curl -fsS https://signal.mosin.uz/health >/dev/null 2>&1; then
    echo "SUCCESS: https://signal.mosin.uz/health is UP!"
    curl -fsS https://signal.mosin.uz/ready && echo ""
    exit 0
  fi
  sleep 2
done

echo "Checking local container status:"
docker compose --env-file "$ENV_FILE" -f "$APP_DIR/deploy/docker-compose.prod.yml" ps
exit 1
