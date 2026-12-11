#!/bin/sh
# Mac → 서버 배포 (PLAN.md §2.8). 저장소 어디서든:
#   sh web-server/scripts/deploy.sh               테스트 → 묶음 → 올림 → 서버에서 바꿔 넣기 → 바깥에서 확인 → 백업 가져오기
#   sh web-server/scripts/deploy.sh --stage-only  올리기까지만 (첫 설치 때 bootstrap.sh 앞에)
#   sh web-server/scripts/deploy.sh --rollback    바로 전 묶음으로 되돌림
# 환경: SSH_KEY (기본 ~/.ssh/mac-test-oci.key), SD_HOST (기본 ubuntu@158.179.193.156), SD_URL (기본 silent-dial.knas.uk)
set -eu
WS="$(cd "$(dirname "$0")/.." && pwd)"
REPO="$(cd "$WS/.." && pwd)"
SSH_KEY="${SSH_KEY:-$HOME/.ssh/mac-test-oci.key}"
SD_HOST="${SD_HOST:-ubuntu@158.179.193.156}"
SD_URL="${SD_URL:-silent-dial.knas.uk}"
SSH="ssh -i $SSH_KEY -o IdentitiesOnly=yes -o ConnectTimeout=10"

if [ "${1:-}" = --rollback ]; then
    $SSH "$SD_HOST" 'sudo bash ~/silent-dial-stage/scripts/install.sh --rollback'
    exit 0
fi

echo "== 1. 테스트"
python3 -m unittest discover -s "$WS/tests" >/dev/null 2>&1 || { python3 -m unittest discover -s "$WS/tests"; exit 1; }
echo "ok"

echo "== 2. 묶음"
B="$(mktemp -d)"
trap 'rm -rf "$B"' EXIT
mkdir -p "$B/site/font" "$B/deploy"
cp -R "$WS/api" "$WS/scripts" "$B/"
cp -R "$WS/site/." "$B/site/"
# Cloudflare가 css·js에 브라우저 캐시 4시간을 붙이므로, 내용이 바뀌면 주소도 바뀌게 (?v=내용 해시)
V=$(cat "$WS/site/style.css" "$WS/site/app.js" | shasum | cut -c1-10)
sed -i '' -e "s|href=\"/style.css\"|href=\"/style.css?v=$V\"|" -e "s|src=\"/app.js\"|src=\"/app.js?v=$V\"|" "$B/site/index.html"
grep -q "style.css?v=$V" "$B/site/index.html" || { echo "캐시 버전 넣기 실패" >&2; exit 1; }
cp "$REPO"/app/fonts/*.ttf "$REPO"/app/fonts/OFL-*.txt "$B/site/font/"
cp "$WS"/deploy/*.service "$WS"/deploy/*.timer "$WS"/deploy/cloudflare-ips.txt "$B/deploy/"
RANGES=$(grep -E '^[0-9]' "$WS/deploy/cloudflare-ips.txt" | tr '\n' ' ')
sed "s|__CLOUDFLARE_RANGES__|$RANGES|" "$WS/deploy/Caddyfile" > "$B/deploy/Caddyfile.rendered"
find "$B" -name __pycache__ -prune -exec rm -rf {} + 2>/dev/null || true
du -sh "$B" | cut -f1

echo "== 3. 올리기 ($SD_HOST:~/silent-dial-stage)"
rsync -az --delete -e "$SSH" "$B/" "$SD_HOST:silent-dial-stage/"
[ "${1:-}" = --stage-only ] && { echo "올리기만 끝"; exit 0; }

echo "== 4. 서버에서 바꿔 넣기"
$SSH "$SD_HOST" 'sudo bash ~/silent-dial-stage/scripts/install.sh'

echo "== 5. 바깥에서 확인 (Cloudflare 거쳐)"
fail=0
chk() { # 이름, 기대 코드, curl 인자...
    name=$1; want=$2; shift 2
    got=$(curl -s -o /dev/null -w '%{http_code}' --max-time 20 "$@" || true)
    if [ "$got" = "$want" ]; then echo "ok    $name ($got)"; else echo "FAIL  $name ($got, 기대 $want)"; fail=1; fi
}
chk "https 페이지" 200 "https://$SD_URL/"
chk "https API" 200 "https://$SD_URL/api/v1/health"
chk "평문 페이지 → https" 308 "http://$SD_URL/"
chk "평문 보드 경로 (서명 없음 → 401)" 401 -X POST -H 'Content-Type: application/json' -d '{}' \
    "http://$SD_URL/api/v1/board/records"
$SSH "$SD_HOST" "sudo -u silentdial python3 /opt/silent-dial/api/admin.py smoke https://$SD_URL http://$SD_URL" || fail=1

echo "== 6. 백업 가져오기"
sh "$WS/scripts/backup-pull.sh" || echo "(백업 가져오기 실패: 배포는 끝남)"
[ $fail = 0 ] && echo "배포 끝" || { echo "확인 실패. 되돌리려면: sh web-server/scripts/deploy.sh --rollback"; exit 1; }
