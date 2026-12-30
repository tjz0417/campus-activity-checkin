#!/usr/bin/env bash
set -euo pipefail

echo "=================================================="
echo " Campus Activity System - Ubuntu One-Click Deploy "
echo "=================================================="

# 1. Ensure 2GB swap exists on 2GB RAM instances for smooth Maven builds
if ! swapon --show | grep -q '/swapfile'; then
    if [ ! -f /swapfile ]; then
        echo "[1/3] Creating 2GB swapfile for build stability..."
        sudo fallocate -l 2G /swapfile || sudo dd if=/dev/zero of=/swapfile bs=1M count=2048
        sudo chmod 600 /swapfile
        sudo mkswap /swapfile
    fi
    sudo swapon /swapfile || true
fi

# 2. Build and start with Docker Compose
echo "[2/3] Building and starting Docker container (ports 80 & 8080)..."
mkdir -p data uploads/posters
sudo docker compose up -d --build

# 3. Wait for readiness
echo "[3/3] Waiting for application health check..."
for i in $(seq 1 30); do
    if curl -sf http://127.0.0.1:8080/api/categories >/dev/null 2>&1; then
        echo ""
        echo "=================================================="
        echo " DEPLOYMENT SUCCESSFUL!"
        echo " Local Check:  http://127.0.0.1:8080"
        echo " Public URLs:  http://<YOUR_SERVER_IP>"
        echo "               http://<YOUR_SERVER_IP>:8080"
        echo "=================================================="
        exit 0
    fi
    sleep 2
done

echo "[WARN] Application is still starting; check logs with: sudo docker logs -f campus-activity-system"
