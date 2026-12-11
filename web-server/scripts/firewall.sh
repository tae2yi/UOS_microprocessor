#!/bin/bash
# 80/443을 Cloudflare IPv4 대역에서만 받음 (PLAN.md §8). 서버에서 sudo로. 여러 번 돌려도 됨.
# 전용 체인 SD-WEB을 만들어 INPUT의 REJECT 줄 앞에서 한 번 넘겨 줍니다. 22번(SSH)은 건드리지 않음.
set -euo pipefail
cd "$(dirname "$0")/.."
[ "$(id -u)" = 0 ] || { echo "sudo로 실행하세요" >&2; exit 1; }
RANGES=$(grep -E '^[0-9]' deploy/cloudflare-ips.txt)
[ -n "$RANGES" ] || { echo "cloudflare-ips.txt가 비었음" >&2; exit 1; }

iptables -N SD-WEB 2>/dev/null || true
iptables -F SD-WEB
for r in $RANGES; do
    iptables -A SD-WEB -s "$r" -p tcp -m multiport --dports 80,443 -m state --state NEW -j ACCEPT
done
if ! iptables -C INPUT -p tcp -m multiport --dports 80,443 -j SD-WEB 2>/dev/null; then
    # 첫 REJECT 줄 번호 (OCI 이미지: 5번 줄 'REJECT all ... icmp-host-prohibited')
    n=$(iptables -L INPUT --line-numbers -n | awk '$2=="REJECT"{print $1; exit}')
    iptables -I INPUT "${n:-1}" -p tcp -m multiport --dports 80,443 -j SD-WEB
fi
netfilter-persistent save >/dev/null
iptables -L INPUT --line-numbers -n | head -12
echo "SD-WEB: $(iptables -S SD-WEB | grep -c ACCEPT) ranges"
