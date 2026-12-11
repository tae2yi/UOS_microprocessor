#!/bin/bash
# 서버 쪽 배포 단계 (deploy.sh가 ssh로 부름). PLAN.md §2.8.
#   sudo bash ~/silent-dial-stage/scripts/install.sh            올린 묶음을 /opt/silent-dial 에 넣고 다시 켬
#   sudo bash ~/silent-dial-stage/scripts/install.sh --rollback 바로 전 묶음(/opt/silent-dial.prev)으로 되돌림
set -euo pipefail
STAGE="$(cd "$(dirname "$0")/.." && pwd)"
[ "$(id -u)" = 0 ] || { echo "sudo로 실행하세요" >&2; exit 1; }
[ -f /etc/silent-dial/env ] || { echo "bootstrap.sh 먼저" >&2; exit 1; }

health() {
    for _ in $(seq 1 20); do
        if curl -fs --max-time 2 http://127.0.0.1:8700/api/v1/health; then echo; return 0; fi
        sleep 0.5
    done
    echo "API가 답하지 않음" >&2
    journalctl -u silent-dial-api -n 20 --no-pager >&2
    return 1
}

if [ "${1:-}" = --rollback ]; then
    [ -d /opt/silent-dial.prev ] || { echo "되돌릴 묶음 없음" >&2; exit 1; }
    rm -rf /opt/silent-dial.bad && mv /opt/silent-dial /opt/silent-dial.bad && mv /opt/silent-dial.prev /opt/silent-dial
    [ -f /opt/silent-dial/Caddyfile ] && cp /opt/silent-dial/Caddyfile /etc/caddy/Caddyfile && systemctl reload caddy
    systemctl restart silent-dial-api && health
    echo "되돌림 끝 (실패한 묶음: /opt/silent-dial.bad)"
    exit 0
fi

# 1. 스키마가 바뀔 수 있으므로 DB가 있으면 먼저 백업 1개
if [ -f /var/lib/silent-dial/leaderboard.db ] && [ -f /opt/silent-dial/api/admin.py ]; then
    echo "== 배포 전 백업"
    sudo -u silentdial python3 /opt/silent-dial/api/admin.py backup   # admin.py가 /etc/silent-dial/env를 직접 읽음
fi

# 2. Caddy 설정 확인 (넣기 전에)
caddy validate --config "$STAGE/deploy/Caddyfile.rendered" --adapter caddyfile >/dev/null 2>&1 \
    || caddy validate --config "$STAGE/deploy/Caddyfile.rendered" --adapter caddyfile
# validate를 root로 돌리면 로그 파일이 root 것으로 생겨 caddy가 못 엶 → 돌려줌
chown -R caddy:caddy /var/log/caddy

# 3. 새 묶음을 옆에 만들고 바꿔 끼움
echo "== 묶음 바꿔 넣기"
NEW=/opt/silent-dial.new
rm -rf "$NEW" && mkdir -p "$NEW"
cp -r "$STAGE/api" "$STAGE/site" "$NEW/"
cp "$STAGE/deploy/Caddyfile.rendered" "$NEW/Caddyfile"
find "$NEW" -name __pycache__ -prune -exec rm -rf {} +
chown -R root:root "$NEW" && chmod -R u=rwX,go=rX "$NEW"
rm -rf /opt/silent-dial.prev
[ -d /opt/silent-dial/api ] && mv /opt/silent-dial /opt/silent-dial.prev || rm -rf /opt/silent-dial
mv "$NEW" /opt/silent-dial

# 4. systemd
install -m 0644 "$STAGE"/deploy/silent-dial-api.service "$STAGE"/deploy/silent-dial-backup.service \
    "$STAGE"/deploy/silent-dial-backup.timer /etc/systemd/system/
systemctl daemon-reload
systemctl enable --quiet silent-dial-api.service silent-dial-backup.timer
systemctl restart silent-dial-api.service
systemctl start silent-dial-backup.timer
echo "== API"
health

# 5. Caddy (바뀌었을 때만 다시 읽음)
if ! cmp -s /opt/silent-dial/Caddyfile /etc/caddy/Caddyfile; then
    echo "== Caddy 설정 바뀜 → reload"
    cp /opt/silent-dial/Caddyfile /etc/caddy/Caddyfile
    systemctl reload caddy || systemctl restart caddy
fi
systemctl is-active caddy silent-dial-api
echo "== 서버 안 확인"
sudo -u silentdial python3 /opt/silent-dial/api/admin.py smoke http://127.0.0.1:8700
