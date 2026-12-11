# 사일런트 다이얼 온라인 기록판 — 운영

> 설계와 결정은 [PLAN.md](PLAN.md)에 있습니다. 이 문서는 운영 방법만 다룹니다.
> 페이지: **https://silent-dial.knas.uk** (보기 전용). 보드는 `http://silent-dial.knas.uk/api/v1/board/*`로 보냅니다 (평문 + HMAC 서명).

## 구성

| 무엇 | 어디 |
|---|---|
| 서버 | OCI VM `158.179.193.156` (Ubuntu 22.04), 사용자 `ubuntu`, 키 `~/.ssh/mac-test-oci.key` |
| 앞단 | Cloudflare 프록시 (SSL Full (strict), Always Use HTTPS 끔) → Caddy :80/:443 |
| API | `silent-dial-api.service`, Python 표준 라이브러리, `127.0.0.1:8700` |
| DB | `/var/lib/silent-dial/leaderboard.db` (SQLite) |
| 비밀 값 | `/etc/silent-dial/env` (root:silentdial 0640). git에 없음 |
| 백업 | 매일 04:00 KST `/var/backups/silent-dial/` 14개 + 배포 때 Mac `~/silent-dial-backups/` |
| 방화벽 | 80/443은 Cloudflare IPv4 대역에서만 (iptables 체인 `SD-WEB`). 22는 그대로 |

## 자주 쓰는 명령 (Mac, 저장소 맨 위에서)

```sh
python3 -m unittest discover -s web-server/tests     # 테스트
sh web-server/scripts/deploy.sh                      # 배포 (테스트 → 올림 → 바꿔 넣기 → 바깥 확인 → 백업 가져오기)
sh web-server/scripts/deploy.sh --rollback           # 바로 전 묶음으로
sh web-server/scripts/backup-pull.sh                 # 백업만 가져오기
```

로컬에서 페이지까지 띄우기 (글꼴은 `app/fonts`에서 복사):

```sh
mkdir -p /tmp/sd-site/font && cp -R web-server/site/. /tmp/sd-site/ && cp app/fonts/*.ttf /tmp/sd-site/font/
SD_KEYS=k1:$(openssl rand -hex 32) SD_DB=/tmp/sd.db SD_SITE=/tmp/sd-site SD_LISTEN=127.0.0.1:8700 python3 web-server/api/server.py
```

## 서버에서 (ssh 뒤)

```sh
journalctl -u silent-dial-api -f                     # API 로그 (요청 한 줄씩, IP는 해시만)
sudo -u silentdial python3 /opt/silent-dial/api/admin.py recent 20
sudo -u silentdial python3 /opt/silent-dial/api/admin.py export > runs.csv
sudo -u silentdial python3 /opt/silent-dial/api/admin.py smoke https://silent-dial.knas.uk http://silent-dial.knas.uk
```

- 숨김·삭제 명령은 없습니다 (12/11 결정, 웹은 보기 전용).
- `smoke`는 DB에 기록을 남기지 않습니다 (서명 없는 기록 401, 점수가 틀린 서명 기록 422, 티켓·RECORDS 응답 서명 확인).

## HMAC 키 받기 (보드 앱 빌드용)

키는 서버가 만들었고 화면·git 어디에도 없습니다. 빌드하는 사람만 한 번 받습니다:

```sh
ssh -i ~/.ssh/mac-test-oci.key ubuntu@158.179.193.156 'sudo grep ^SD_KEYS= /etc/silent-dial/env'
```

`SD_KEYS=k1:<64자 hex>`의 `k1`과 hex를 `app/leaderboard.properties`(git 제외)에 넣습니다 (PLAN.md §5.5). 팀원에게는 메신저 등으로 따로 전합니다.

키 바꾸기: env의 `SD_KEYS`에 `,k2:<새 hex>`를 더하고 `sudo systemctl restart silent-dial-api` → 앱을 k2로 새로 냄 → 옛 앱이 다 바뀐 뒤 `k1:` 항목을 뺌.

## 복원

```sh
sudo systemctl stop silent-dial-api
sudo -u silentdial sh -c 'gunzip -c /var/backups/silent-dial/leaderboard-YYYYmmdd-HHMMSS.db.gz > /var/lib/silent-dial/leaderboard.db'
sudo rm -f /var/lib/silent-dial/leaderboard.db-wal /var/lib/silent-dial/leaderboard.db-shm
sudo systemctl start silent-dial-api
```

## Cloudflare 설정 (대시보드 → knas.uk)

| 설정 | 값 |
|---|---|
| DNS `silent-dial` A `158.179.193.156` | Proxied (주황 구름) |
| SSL/TLS 모드 | Full (strict) |
| Always Use HTTPS | 끔 (켜면 보드 전송이 깨짐) |
| Bot Fight Mode / Under Attack | 쓰려면 `/api/v1/board/*`를 WAF 규칙으로 건너뜀 |
| Web Analytics (자동 삽입) | 꺼도 됨. 켜 두어도 페이지 CSP가 막음 (콘솔에 오류 한 줄) |

Cloudflare 대역이 바뀌면 `deploy/cloudflare-ips.txt`를 고치고 배포한 뒤 서버에서 `sudo bash ~/silent-dial-stage/scripts/firewall.sh`.
DNS only(회색 구름)로 바꾸면 방화벽이 Cloudflare 대역만 받으므로 사이트가 막힙니다. 그때는 `SD-WEB` 규칙을 `0.0.0.0/0`으로 바꿔야 합니다.

## 처음 설치 (기록, 12/11에 함)

```sh
sh web-server/scripts/deploy.sh --stage-only
ssh -i ~/.ssh/mac-test-oci.key ubuntu@158.179.193.156 'sudo SWAP=1 RPCBIND_OFF=1 bash ~/silent-dial-stage/scripts/bootstrap.sh'
sh web-server/scripts/deploy.sh
```
