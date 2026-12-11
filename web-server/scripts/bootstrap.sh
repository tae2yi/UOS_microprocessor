#!/bin/bash
# 서버 첫 설치 (한 번, 승인 뒤). PLAN.md §2.8, §8, §9 P3.
# deploy.sh가 올린 ~/silent-dial-stage 에서 실행:  sudo SWAP=1 RPCBIND_OFF=1 bash scripts/bootstrap.sh
# 여러 번 돌려도 같은 결과 (이미 된 것은 건너뜀). 비밀 값은 처음 한 번만 만들고 화면에 찍지 않음.
set -euo pipefail
cd "$(dirname "$0")/.."
[ "$(id -u)" = 0 ] || { echo "sudo로 실행하세요" >&2; exit 1; }

say() { printf '\n== %s\n' "$*"; }

say "1. Caddy (공식 apt 저장소)"
if ! command -v caddy >/dev/null; then
    apt-get update -q
    apt-get install -y -q debian-keyring debian-archive-keyring apt-transport-https curl gnupg
    curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/gpg.key' \
        | gpg --dearmor --yes -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
    curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt' \
        > /etc/apt/sources.list.d/caddy-stable.list
    chmod o+r /usr/share/keyrings/caddy-stable-archive-keyring.gpg /etc/apt/sources.list.d/caddy-stable.list
    apt-get update -q
    apt-get install -y -q caddy
else
    echo "이미 있음: $(caddy version)"
fi
mkdir -p /var/log/caddy && chown caddy:caddy /var/log/caddy
# 패키지 기본 설정(:80 환영 페이지)으로 떠 있지 않게. 우리 설정은 install.sh가 넣고 다시 켬
grep -q silent-dial /etc/caddy/Caddyfile 2>/dev/null || systemctl stop caddy

say "2. 사용자와 폴더"
id silentdial >/dev/null 2>&1 || useradd --system --no-create-home --home-dir /var/lib/silent-dial \
    --shell /usr/sbin/nologin silentdial
install -d -o root -g root -m 0755 /opt/silent-dial
install -d -o silentdial -g silentdial -m 0750 /var/lib/silent-dial /var/backups/silent-dial
install -d -o root -g silentdial -m 0750 /etc/silent-dial

say "3. 비밀 값 (/etc/silent-dial/env)"
if [ ! -f /etc/silent-dial/env ]; then
    umask 077
    {
        echo "SD_KEYS=k1:$(python3 -c 'import secrets;print(secrets.token_hex(32))')"
        echo "SD_IP_SALT=$(python3 -c 'import secrets;print(secrets.token_hex(16))')"
        echo "SD_DB=/var/lib/silent-dial/leaderboard.db"
        echo "SD_LISTEN=127.0.0.1:8700"
        echo "SD_BACKUP_DIR=/var/backups/silent-dial"
    } > /etc/silent-dial/env
    chown root:silentdial /etc/silent-dial/env
    chmod 0640 /etc/silent-dial/env
    echo "만듦 (키는 화면에 찍지 않음. 받는 법: web-server/README.md)"
else
    echo "이미 있음 (그대로 둠)"
fi

say "4. 방화벽 (80/443은 Cloudflare 대역에서만)"
bash scripts/firewall.sh

if [ "${SWAP:-0}" = 1 ]; then
    say "5. 스왑 1GB"
    if ! swapon --show | grep -q /swapfile; then
        fallocate -l 1G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
        grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
        echo 'vm.swappiness=10' > /etc/sysctl.d/90-silent-dial-swap.conf && sysctl -q -p /etc/sysctl.d/90-silent-dial-swap.conf
    fi
    swapon --show
fi

if [ "${RPCBIND_OFF:-0}" = 1 ]; then
    say "6. rpcbind 끄기"
    systemctl disable --now rpcbind.service rpcbind.socket 2>/dev/null || true
    systemctl is-active rpcbind.service || true
fi

say "끝. 다음: deploy.sh (코드·페이지·설정 배포)"
