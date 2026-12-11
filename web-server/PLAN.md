# 사일런트 다이얼 — 온라인 기록판 계획

> **상태 (12/11): P0~P4 끝, 서버 운영 중.** 계획 승인 → P2 코드·테스트 → P3 서버 설치·배포 (승인받음) → P4 페이지. 다음은 P5 (보드 앱, `work/multiplayer`가 합쳐진 뒤)와 P6 (복원 연습). 운영 방법은 [README.md](README.md).
> 목표: EEPROM 랭킹(이니셜 3자, Top 5)을 없앱니다. 탈출에 성공하면 보드가 "기록판에 올릴까요?"를 묻고, 플레이어가 동의하면 닉네임과 기록을 서버로 보냅니다. 누구나 **https://leaderboard.example.com** 에서 기록판을 봅니다.
> 웹은 **보기 전용**입니다 (숨김·삭제·관리 화면 없음). 대신 게임만큼 공들여 꾸밉니다.
> 서버 코드는 이 폴더(`web-server/`)에 둡니다. 보드 앱 변경(§5)은 계획만 쓰고, 구현은 승인 뒤 다른 담당이 합니다.

---

## 0. 한눈에

| 항목 | 정한 것 (제안) |
|---|---|
| 서버 | Oracle VM 1대 (1 OCPU, RAM 1GB). Caddy(자동 HTTPS) → Python 표준 라이브러리 API → SQLite |
| 보드 → 서버 | **평문 HTTP + HMAC 서명**, 보드 전용 경로 `/api/v1/board/*`만. 보드 앱이 `HttpURLConnection`으로 보통 웹 요청(POST JSON)을 보냄. SSH 아님. 키는 보내지 않고 서명값만 감 (§3) |
| 폰·PC → 서버 | 보통 HTTPS (Let's Encrypt, Caddy가 갱신) |
| 올리는 판 | **탈출(CLEAR)한 판만, 플레이어가 동의할 때만.** 싱글 NORMAL·HIGH, DEMO, VERSUS(도둑 승). 금고만 버전은 안 보냄 |
| 닉네임 | 2~10자, `A-Z 0-9`. **보드 터치 화면의 안드로이드 키보드**로 입력, 지난 닉네임을 미리 채움 (§5.2) |
| 조작 방지 | HMAC 서명(키는 나눠 섞어 넣음) + 서버 점수·시간 검사 + **판 시작 티켓** (§4.6) |
| 오프라인 | **오프라인으로 시작한 판은 기록하지 않음** (티켓 필수, 12/11 결정). 티켓을 받은 뒤 판 도중 끊긴 기록만 `/sdcard/silentdial/` 큐에 쌓였다가 보냄. 게임은 절대 기다리지 않음 |
| 보드 RECORDS | 서버 상위 10개를 받아 캐시. 오프라인이면 캐시 + "보낼 기록 n개" |
| 웹 기록판 | 탭 NORMAL · HIGH · VERSUS · DEMO, 보기 BEST PER NAME / ALL RUNS / TODAY. 영어. 주인공은 도둑이 아니므로 "thief"라는 말은 쓰지 않음 (12/11) |
| DNS | Cloudflare A 레코드, **프록시 켬 (주황 구름)** (12/11 사용자가 등록, §7) |
| 방화벽 | VM iptables와 OCI 보안 목록 둘 다 80/443이 막혀 있음. 둘 다 열어야 함 (§8) |

```
 보드 (Android 4.4, 폰 핫스팟)                     폰·PC 브라우저
   │ http://leaderboard.example.com/api/v1/board/*         │ https://leaderboard.example.com/
   │ (HMAC 서명, 평문)                                  │ (TLS 1.2/1.3)
   ▼                                                    ▼
 ┌──────────────── Oracle VM 203.0.113.10 ─────────────────┐
 │ Caddy :80 / :443  ── 정적 파일 /opt/silent-dial/site        │
 │   └─ /api/* ─▶ silent-dial-api 127.0.0.1:8700 (Python)     │
 │                    └─ SQLite /var/lib/silent-dial/*.db      │
 │ 매일 백업 타이머 ─▶ /var/backups/silent-dial (+ Mac으로 pull) │
 └────────────────────────────────────────────────────────────┘
```

---

## 1. 지금 상태 (12/11 조사, 읽기만 함)

### 1.1 서버

| 항목 | 값 |
|---|---|
| 형태 | OCI `VM.Standard.E2.1.Micro` (Always Free 크기), 리전 `ap-chuncheon-1`, 호스트 이름 `test-vnic` |
| OS | Ubuntu 22.04.5 LTS, 커널 6.8.0-1062-oracle, x86_64 |
| CPU / RAM / 디스크 | AMD EPYC 7551 1 OCPU = vCPU 2개 / **956MB, 스왑 없음** (가용 약 580MB) / 49GB 중 2.5GB 사용 |
| 네트워크 | 사설 10.0.0.2, 공인 203.0.113.10, **IPv6 없음**, 대역폭 0.48Gbps |
| 있는 것 | python3 3.10.12 (sqlite 3.37.2, 창 함수 동작 확인), git, rsync, snap(oracle-cloud-agent, lxd) |
| 없는 것 | nginx, caddy, docker, node, go, sqlite3 CLI, certbot, pip3 |
| 열린 포트 (VM 안) | 22 (sshd), 111 (rpcbind, 0.0.0.0), 53 (127.0.0.53, resolved) |
| VM 방화벽 | iptables: INPUT은 ESTABLISHED·ICMP·lo·**tcp 22만 허용, 나머지 REJECT** (5번 줄). `netfilter-persistent`가 `/etc/iptables/rules.v4`로 유지. ufw는 꺼져 있음 |
| 권한 | 로그인 사용자 `ubuntu` (`opc`로 들어가면 ubuntu를 쓰라고 함), **비밀번호 없는 sudo 있음** |
| sshd | `PasswordAuthentication no` (키만) |
| 자동 업데이트 | `unattended-upgrades` 켜짐 |
| 시각 | UTC, NTP 동기화됨 |

### 1.2 바깥에서 본 접속

- 이 Mac의 네트워크는 **어느 포트든 TCP 연결이 "열림"으로 보입니다** (54321, 3306도). 중간 프록시가 받는 것이라 `nc` 결과는 믿을 수 없습니다.
- 대신 응답 방식으로 판단했습니다. 22번은 실제 SSH가 바로 답합니다. 80·443·9번은 **25초 동안 아무 응답이 없습니다.** VM의 iptables였다면 바로 거절(ICMP)이 왔을 것이므로, **OCI 보안 목록(VCN)에서 조용히 버리는 것으로 추정합니다.**
- 결론: **OCI 보안 목록 + VM iptables 둘 다** 80/443을 열어야 합니다 (§8).

### 1.3 DNS

| 질의 | 결과 |
|---|---|
| `leaderboard.example.com` A | 처음엔 **NXDOMAIN**. 12/11 사용자가 프록시 켠 A 레코드 등록 (§7) |
| `example.com` NS | `ns1.example-dns.com`, `ns2.example-dns.com` → **Cloudflare에서 관리** |
| `example.com` A / AAAA / CAA | 없음 / 없음 / 없음 (CAA가 없으니 Let's Encrypt 발급에 제한 없음) |

### 1.4 SSH 키

- `~/.ssh/server.key`의 권한이 **0644**라 ssh가 키를 거부합니다. 조사할 때는 임시 사본(0600)을 쓰고 지웠습니다.
- 사용자 조치: `chmod 600 ~/.ssh/server.key` (배포 스크립트가 이 키를 씀).

### 1.5 보드 쪽 사실 (저장소 기록)

- Android 4.4 (API 19), Java 8 소스, Gradle 없음, 외부 라이브러리 없음. `org.json`, `HttpURLConnection`, `javax.crypto.Mac`(HmacSHA256)은 기본으로 있음.
- **보드 시각이 2013-01-01이었음** (`board-check/점검절차.md`). 와이파이가 없으면 시계가 맞을 보장이 없습니다. → 인증서 날짜 검사, 시각 기반 재전송 방지가 깨집니다.
- 네트워크는 폰 핫스팟에 붙었을 때만. 평소에는 오프라인일 수 있습니다.
- 보드는 용량이 모자라 **앱을 지우고 다시 설치**하는 일이 잦습니다 (`app/README.md`). 이때 앱 내부 데이터가 지워집니다. EEPROM은 이를 견뎠으므로, 대신할 저장소는 `/sdcard/silentdial/` (진동 조정 파일이 이미 쓰는 폴더)로 합니다.
- 이니셜은 지금 다이얼로 A~Z를 고르고 가운데=확정, 왼쪽=지움, 아래=건너뜀 (`GameEngine.resultPress`). Top 5에 들 때만 입력합니다.
- **보드에 터치 화면과 안드로이드 키보드가 있습니다** (12/11 adb로 확인: Android 4.4.2, 기본 입력기 `com.android.inputmethod.latin/.LatinIME`, Google 한국어 키보드도 있음). 그래서 닉네임은 다이얼 글자판 대신 화면 키보드로 받습니다.
- 타이틀 메뉴는 `work/multiplayer`에서 SINGLE PLAY / MULTI PLAY / HOW TO PLAY / RECORDS로 바뀌는 중입니다. SINGLE PLAY = DEMO / NORMAL / HIGH (NORMAL = `Difficulty.EASY`, HIGH = `Difficulty.HARD`). VERSUS는 보드 = 도둑, 폰 = 관제사이고 도둑이 탈출(CLEAR)하면 도둑 승입니다 (`docs/multiplayer.md`).
- 제한 시간: 맵 EASY 420초, HARD 540초, VERSUS 300초 (`VS_TIME_SEC`, EASY 규칙·경비원 1명), DEMO 600초 (`DEMO_TIME_SEC`, 답 고정). 탈출 40초, DEMO 탈출 90초.

---

## 2. 구조와 스택

### 2.1 고른 것과 이유

| 부분 | 선택 | 이유 |
|---|---|---|
| 리버스 프록시 | **Caddy 2** (공식 apt 저장소) | 인증서 발급·갱신 자동, 설정 20줄, 메모리 약 30~40MB. 평문 보드 경로와 HTTPS 리다이렉트를 한 파일에서 정함 |
| API | **Python 3.10 표준 라이브러리만** (`http.server.ThreadingHTTPServer`, `sqlite3`, `hmac`) | 서버에 이미 있음. pip·venv 없음 → 배포는 파일 복사 + 재시작. 팀이 `tools/*.py`로 익숙함. 메모리 약 20MB |
| DB | **SQLite** (WAL) 파일 1개 | 기록 수천 건 규모. 백업은 파일 복사 수준 |
| 프로세스 관리 | systemd 서비스 + 타이머 | 재시작, 로그(journald), 매일 백업 |
| 대안 | nginx + certbot | Ubuntu 기본 저장소라 외부 apt 저장소가 필요 없음. 대신 설정·갱신 훅이 길어짐. Caddy 저장소 추가가 싫으면 이쪽 |
| 안 쓰는 것 | Docker, Node, Go | RAM 1GB·스왑 없음에 층만 늘어남. Go는 Mac에도 없음 |

- Python `http.server`는 "운영용 아님"이라는 경고가 있지만, 앞에 Caddy가 있고 요청이 분당 몇 건이라 충분합니다. API는 127.0.0.1에만 엽니다.
- HTTP/3(UDP 443)은 끕니다 (`protocols h1 h2`). 열 포트를 TCP 80/443 둘로 줄이기 위해서입니다.

### 2.2 저장소 폴더 (`web-server/`)

```
web-server/
  PLAN.md                 이 문서
  README.md               (P6) 운영 방법: 배포, 업데이트, 백업·복원, 키 받기
  api/
    server.py             라우팅, 서명 확인, 요청 크기 제한, JSON 응답 (로컬에서는 SD_SITE로 페이지도 줌)
    store.py              SQLite 열기, 스키마 이전(PRAGMA user_version), 티켓, 질의
    rules.py              점수식과 검사 (rules 버전별). GameEngine.score()와 같아야 함
    names.py              닉네임 정규화·검사, 금칙어
    sign.py               HMAC 서명 (요청·응답)
    ratelimit.py          메모리 토큰 버킷
    admin.py              서버에서 쓰는 명령 (목록, CSV, 백업, 배포 확인 smoke). 숨김·삭제 없음
    blocklist.txt         금칙어 (보드 앱도 빌드 때 같은 파일을 복사해 씀)
  site/
    index.html  app.js  style.css  icon.svg     기록판 페이지 (라이브러리·CDN 없음)
    (font/는 배포 때 app/fonts에서 복사. 저장소에 두 번 넣지 않음)
  deploy/
    Caddyfile             __CLOUDFLARE_RANGES__ 자리를 deploy.sh가 채움
    cloudflare-ips.txt    Cloudflare IPv4 대역 (Caddy trusted_proxies, iptables)
    silent-dial-api.service
    silent-dial-backup.service  silent-dial-backup.timer
    env.example           비밀 값 이름만 (실제 값은 서버 /etc/silent-dial/env)
  scripts/
    bootstrap.sh          서버 첫 설치 (한 번, 승인 뒤): Caddy, 사용자·폴더, 비밀 값, 방화벽, 선택 항목
    firewall.sh           80/443을 Cloudflare 대역에서만 (전용 체인 SD-WEB)
    install.sh            서버 쪽 바꿔 넣기·되돌리기 (deploy.sh가 부름)
    deploy.sh             Mac → 서버 배포 + 바깥에서 확인
    backup-pull.sh        서버 백업을 Mac으로
  tests/
    test_api.py           python3 -m unittest discover -s web-server/tests (표준 라이브러리, 임시 DB)
    vectors.json          HMAC·점수·닉네임 시험 벡터. Java 테스트(app/test.sh)도 같은 파일을 읽음
```

### 2.3 서버 위의 배치

| 경로 | 내용 | 소유 |
|---|---|---|
| `/opt/silent-dial/api/`, `/opt/silent-dial/site/` | 배포된 코드·페이지 (덮어씀) | root, 읽기 전용 |
| `/var/lib/silent-dial/leaderboard.db` | DB | `silentdial` (전용 시스템 사용자, 로그인 없음) |
| `/etc/silent-dial/env` | `SD_KEYS`(HMAC 키, kid별), `SD_IP_SALT`, `SD_DB`, `SD_LISTEN` | root:silentdial 0640 |
| `/var/backups/silent-dial/` | 매일 백업 14개 | `silentdial` |
| `/etc/caddy/Caddyfile` | 저장소 `deploy/Caddyfile` 복사본 | root |
| `/var/log/caddy/` | 접근 기록 (10MB × 5개 돌림) | caddy |

### 2.4 Caddyfile 초안

```caddyfile
{
    servers {
        protocols h1 h2                  # HTTP/3(UDP) 안 씀
        trusted_proxies static <Cloudflare IPv4 대역들>   # deploy/cloudflare-ips.txt에서 채움
        client_ip_headers CF-Connecting-IP                # 진짜 방문자 IP (속도 제한용)
    }
}

leaderboard.example.com {
    encode zstd gzip
    header {
        X-Content-Type-Options nosniff
        Referrer-Policy no-referrer
        Content-Security-Policy "default-src 'self'; img-src 'self' data:; connect-src 'self'"
        -Server
    }
    handle /api/* {
        request_body { max_size 4KB }
        reverse_proxy 127.0.0.1:8700 { header_up X-Real-IP {client_ip} }
    }
    handle {
        root * /opt/silent-dial/site
        file_server
    }
    log { output file /var/log/caddy/silent-dial.log { roll_size 10MiB roll_keep 5 } }
}

# 보드 전용 평문 경로. http:// 블록을 따로 쓰면 Caddy는 이 호스트의 자동 리다이렉트를 하지 않고,
# 인증서 발급용 ACME 확인(/.well-known/acme-challenge/)은 그대로 처리합니다.
http://leaderboard.example.com {
    handle /api/v1/board/* {
        request_body { max_size 4KB }
        reverse_proxy 127.0.0.1:8700 { header_up X-Real-IP {client_ip} }
    }
    handle { redir https://{host}{uri} 308 }
}
```

- Cloudflare 프록시 뒤라 방문자 → Cloudflare → 이 서버 순서입니다. SSL 모드 Full이면 Cloudflare는 방문자가 쓴 방식 그대로 서버에 붙습니다 (HTTPS는 443, 보드의 평문은 80). 그래서 위 두 블록이 그대로 동작합니다.
- 인증서는 Caddy가 Let's Encrypt HTTP-01로 받습니다 (Cloudflare가 80번의 `/.well-known/acme-challenge/`를 그대로 넘겨 줌). 안 되면 Cloudflare Origin CA 인증서(15년)를 대신 씁니다.
- HSTS는 처음에는 넣지 않고, 안정되면 `max-age=86400`부터 붙입니다 (보드는 HSTS를 따르지 않으므로 영향 없음).

### 2.5 systemd

- `silent-dial-api.service`: `User=silentdial`, `EnvironmentFile=/etc/silent-dial/env`, `ExecStart=/usr/bin/python3 /opt/silent-dial/api/server.py`, `Restart=on-failure`, `MemoryMax=150M`, `NoNewPrivileges=yes`, `ProtectSystem=strict`, `ReadWritePaths=/var/lib/silent-dial`, `ProtectHome=yes`, `PrivateTmp=yes`.
- `silent-dial-backup.timer`: 매일 19:00 UTC (= 04:00 KST). 서비스는 `api/admin.py backup` → `sqlite3.Connection.backup()`으로 일관된 사본을 만들고 gzip, 14개를 넘으면 오래된 것부터 지움.
- Caddy는 패키지가 주는 `caddy.service`를 그대로 씁니다.

### 2.6 로그

| 무엇 | 어디 | 보는 법 |
|---|---|---|
| API (요청 한 줄 요약, 거절 이유) | journald | `journalctl -u silent-dial-api -f` |
| Caddy 접근 기록 | `/var/log/caddy/silent-dial.log` (JSON) | `tail` |
| Caddy 자체 (인증서 발급 등) | journald | `journalctl -u caddy` |

- API 로그와 DB에는 IP 원문을 남기지 않습니다. `sha256(IP + SD_IP_SALT)` 앞 16자만 (속도 제한·악용 추적용). Caddy 접근 기록에는 IP가 남고 약 50MB에서 돌려 지워집니다.

### 2.7 백업

1. 서버: 매일 gzip 사본 14개 (`/var/backups/silent-dial/`).
2. Mac: `scripts/backup-pull.sh`가 최신 사본을 `~/silent-dial-backups/`로 가져옵니다 (배포할 때마다 자동으로 한 번, 원하면 수동).
3. 복원: 서비스를 멈추고 `gunzip` 한 파일을 DB 자리에 놓고 다시 켬. P6에서 한 번 연습합니다.

### 2.8 배포와 업데이트 (`scripts/deploy.sh`, Mac에서)

```
sh web-server/scripts/deploy.sh            # 기본: 코드·페이지·설정 배포
```

1. `python3 -m unittest web-server/tests` 통과해야 진행.
2. 임시 폴더에 묶음 생성: `api/`, `site/` + `app/fonts/*.ttf` → `site/font/`, `app/web/icon.svg`.
3. `rsync -az --delete` 로 서버 `~/silent-dial-stage/`에 올림 (키: `SSH_KEY`, 기본 `~/.ssh/server.key`, 사용자 `ubuntu`).
4. 서버에서 `sudo install`로 `/opt/silent-dial/`에 바꿔 넣고, Caddyfile이 바뀌었으면 `caddy validate` 후 `systemctl reload caddy`.
5. DB 스키마 이전은 API가 켜질 때 `PRAGMA user_version`을 보고 스스로 합니다 (먼저 백업 1개).
6. `systemctl restart silent-dial-api` → 확인: `curl https://leaderboard.example.com/api/v1/health`, 평문 보드 경로, 페이지 200.
7. 실패하면 이전 묶음(`/opt/silent-dial.prev/`)으로 되돌리는 `deploy.sh --rollback`.

- `bootstrap.sh`는 처음 한 번만 (P3, 승인 필요): Caddy 저장소 추가·설치, `silentdial` 사용자와 폴더, iptables 80/443, 비밀 값 생성, systemd 등록.

### 2.9 자원 예산

| | 메모리 | 비고 |
|---|---|---|
| 지금 쓰는 것 | 약 230MB | snapd, oracle-cloud-agent 등 |
| Caddy | 30~40MB | |
| API | 약 20MB | 상한 `MemoryMax=150M` |
| 여유 | 약 500MB | `apt upgrade` 때 잠깐 많이 씀 → **스왑 파일 1GB 추가를 제안** (선택, 승인 필요) |

---

## 3. Android 4.4 TLS 문제와 선택

### 3.1 문제

| 문제 | 내용 |
|---|---|
| 루트 인증서 | Android 4.4 저장소에 Let's Encrypt의 ISRG Root X1이 없음. 예전 교차 서명(DST Root CA X3)은 2021년에 만료됐고, Let's Encrypt는 루트·중간 인증서를 바꾸는 중이고 인증서 수명도 짧아지는 중 |
| 프로토콜 | API 16~19의 소켓은 TLS 1.1/1.2를 지원하지만 기본으로 켜져 있지 않음. `SSLSocketFactory`를 감싸 `setEnabledProtocols`로 켜야 함 |
| 암호 묶음 | API 19 기본 소켓이 AES-GCM을 지원하는지 불확실 (Android 문서상 GCM은 API 20부터). Caddy 기본값은 AEAD(GCM·ChaCha20)만이라, 안 맞으면 서버에 CBC-SHA 묶음을 추가해야 함 |
| 보드 시계 | 2013-01-01이면 어떤 인증서든 "아직 유효하지 않음"으로 실패 |

### 3.2 선택지

| | A. 루트 인증서 동봉 | B. 우리 키 고정 (핀) | **C. 평문 + HMAC (추천)** |
|---|---|---|---|
| 방법 | 앱에 ISRG Root X1(+X2, 새 루트)을 넣은 TrustManager + TLS 1.2 소켓 팩토리 | Caddy가 따로 연 포트(예: 8443)에 10년짜리 자체 서명 인증서. 앱은 그 공개키만 믿고 날짜는 안 봄 | 보드 전용 경로만 평문 HTTP. 요청 본문에 HMAC-SHA256 서명, 보드가 받는 응답에도 서명 |
| 보드 시계 2013 | 실패 (날짜 검사를 직접 빼야 함) | 괜찮음 | 괜찮음 |
| Let's Encrypt 체인 변경 | 앱 업데이트 필요할 수 있음 | 상관없음 | 상관없음 |
| 암호 묶음 맞추기 | 필요 | 필요 | 없음 |
| 보드 코드 | 보안 코드 약 100줄 | 약 80줄 + 포트 하나 더 | 서명 약 30줄 |
| 전송 중 내용 보호 | 됨 | 됨 | 안 됨 (닉네임·점수는 어차피 공개) |
| 전송 중 위변조 | 막음 | 막음 | 막음 (서명) |
| 가짜 서버 (핫스팟 중간자) | 막음 | 막음 | 응답 서명으로 막음 |
| APK에서 비밀을 꺼낸 사람 | 못 막음 | 못 막음 | 못 막음 |

### 3.3 추천: C

- 진짜 위험은 "APK를 가진 사람이 가짜 기록을 만드는 것"이고, 이것은 세 방법 모두 같습니다 (§4.6). TLS가 더해 주는 것은 공개 데이터의 기밀성뿐입니다.
- C는 보드 시계, Android 4.4 소켓, Let's Encrypt 체인 변경 어느 것에도 걸리지 않습니다. 발표(12/18)까지 시간이 짧아 실패 지점이 적은 쪽을 고릅니다.
- 폰·PC가 보는 페이지와 나머지 API는 모두 HTTPS입니다. 평문은 `/api/v1/board/*`뿐이고, 그 밖의 평문 요청은 HTTPS로 넘깁니다.
- 나중에 원하면 B로 올릴 수 있습니다. 서명 형식은 그대로 두고 전송만 바꾸면 됩니다.

---

## 4. API

### 4.1 엔드포인트

| 요청 | 평문 허용 | 쓰는 곳 | 응답 |
|---|---|---|---|
| `POST /api/v1/board/ticket` | 예 | 보드: 판 시작 때 티켓 받기 (서명 필수, 응답 서명) | `{ok, ticket}` |
| `POST /api/v1/board/records` | 예 | 보드: 기록 1건 보내기 (서명·티켓 필수) | `{ok, id, rank, total, best, duplicate}` |
| `GET /api/v1/board/top?cat=EASY&n=10&nonce=…` | 예 | 보드 RECORDS 캐시 (응답 서명) | 상위 n개 (닉네임별 최고) |
| `GET /api/v1/leaderboard?cat=EASY&view=best&limit=50` | 아니오 | 웹 페이지 | 순위 목록. `view` = `best` / `all` / `today` |
| `GET /api/v1/recent?limit=20` | 아니오 | 웹 페이지 "최근 판" | 최근 기록 (모든 종류) |
| `GET /api/v1/players/{NICK}` | 아니오 | 웹 페이지 개인 화면 | 종류별 최고, 최근 20판 |
| `GET /api/v1/stats` | 아니오 | 웹 페이지 머리 | 기록 수, 사람 수, 오늘 기록 수 |
| `GET /api/v1/health` | 아니오 | 배포 확인 | `{ok, runs}` |

- 기록 종류 `cat`: `EASY` · `HARD` (싱글, 엔진 enum 그대로) · `VERSUS` · `DEMO`. 화면 글자는 **NORMAL · HIGH · VERSUS · DEMO** (NORMAL = EASY, HIGH = HARD). 응답에 `label`도 넣습니다. 종류끼리 섞지 않습니다 (DEMO는 답이 고정이라 점수를 비교할 수 없음).
- `view=today`는 KST 오늘 0시부터 (발표일 12/18용).
- 목록 정렬: 점수 내림차순 → `playSec` 오름차순 → 먼저 들어온 기록.
- 읽기 응답은 `Cache-Control: public, max-age=10`.

### 4.2 기록 보내기

요청 본문 (UTF-8 JSON, 한 건):

```json
{
  "v": 1,
  "rid": "9f1c2e7a5b3d4c60a1e2f3b4c5d6e7f8",
  "board": "b6a03c1d9e8f7a6b5c4d3e2f1a0b9c8d",
  "app": "1.5-3dd54fa",
  "rules": 1,
  "nickname": "VIZ",
  "cat": "EASY", "outcome": "CLEAR",
  "ticket": "3b0c9a1e5d7f4a2c8e6b1d0f9a3c5e7b",
  "score": 5181,
  "opened": 3, "escaped": true,
  "timeLeft": 211, "escapeLeft": 17,
  "maxSuspicion": 38, "wrong": 1, "keypadWrong": 0, "hints": 2,
  "playSec": 251,
  "seed": 8120394471,
  "clientEndMs": 1357000000000,
  "clientSendMs": 1357000360000
}
```

| 필드 | 뜻 |
|---|---|
| `rid` | 판이 끝날 때 보드가 만든 무작위 128비트. **같은 기록을 여러 번 보내도 한 번만 저장** (재시도·재전송 방지) |
| `board` | 보드 id. 처음 켤 때 무작위로 만들어 `/sdcard/silentdial/board.id`에 둠 (앱을 다시 깔아도 유지) |
| `rules` | 점수식 버전. 엔진의 점수식을 바꾸면 올림. 서버는 아는 버전만 받음 |
| `cat`, `outcome` | 기록 종류 (§4.1). `outcome`은 지금 `CLEAR`만 받음 (나중에 넓힐 수 있게 필드는 둠) |
| `ticket` | 판 시작 때 받은 티켓 (§4.6). **필수.** 없으면 보드는 보내지 않음 |
| 점수 요소 | `GameEngine.score()`의 입력 전부. 서버가 다시 계산해 `score`와 맞는지 봄 |
| `clientEndMs`, `clientSendMs` | 보드 시계(틀려도 됨). 서버는 `서버 시각 − (send − end)`로 실제 판 시각을 계산. 차이가 0~30일 밖이면 받은 시각을 씀 |

서명 (헤더):

```
X-SD-Key: k1
X-SD-Sig: hex( HMAC-SHA256( key[k1], "SD1\n" + METHOD + "\n" + PATH?QUERY + "\n" + BODY ) )
```

- 서버는 JSON을 해석하기 **전에** 받은 바이트 그대로 서명을 확인합니다 (JSON 정규화 문제 없음). 비교는 `hmac.compare_digest`.
- 보드가 받는 `GET /api/v1/board/top` 응답에도 서버가 `X-SD-Sig: hex(HMAC(key, "SD1R\n" + PATH?QUERY + "\n" + BODY))`를 붙입니다. 질의에 보드가 만든 `nonce`가 들어가므로 옛 응답을 다시 보내는 것도 걸러집니다.
- 시각 기반 재전송 창은 쓰지 않습니다 (보드 시계를 믿을 수 없음). 재전송은 `rid` 중복으로 막습니다.

응답:

| 상황 | 코드 | 본문 | 보드가 할 일 |
|---|---|---|---|
| 저장됨 | 201 | `{"ok":true,"id":412,"rank":3,"total":41,"best":true}` | 큐에서 지우고 결과 화면에 `RANK 3 / 41` |
| 이미 있음 (`rid` 중복) | 200 | `{"ok":true,"duplicate":true,"id":412,"rank":3,...}` | 큐에서 지움 |
| 서명 틀림 | 401 | `{"ok":false,"error":"SIG"}` | 큐에 남김, 로그 (키 문제는 앱을 고쳐야 함) |
| 검증 실패 | 422 | `{"ok":false,"error":"NAME"|"SCORE"|"RANGE"|"RULES"|"TIME"|"OUTCOME"|"TICKET"}` | 큐에서 지우고 로그 (다시 보내도 같음). `NAME`은 보드가 입력할 때 먼저 걸러서 보통 안 옴 |
| 너무 잦음 | 429 | `Retry-After` | 그만큼 기다림 |
| 서버 오류 | 5xx | | 큐에 남기고 나중에 |

### 4.3 검증 (rules 1)

| 항목 | 규칙 |
|---|---|
| 형식 | 본문 4KB 이하, 모르는 필드는 무시, 필수 필드 빠지면 422 |
| 열거값 | `cat` ∈ EASY·HARD·VERSUS·DEMO, `outcome` = CLEAR (그 밖은 422 OUTCOME) |
| 제한 시간 | 종류별 `limit`: EASY 420, HARD 540, VERSUS 300, DEMO 600. 탈출 `esc`: 40, DEMO 90 |
| 범위 | `opened` 2~3 (키패드 문·메인 금고는 열어야 탈출, 작은 금고는 건너뛸 수 있음. DEMO는 대본에서 건너뜀, 12/11), `escaped` = true, `maxSuspicion` 0~100, `wrong`·`keypadWrong`·`hints` 0~200, `timeLeft` 0~`limit`, `escapeLeft` 0~`esc` |
| 점수 | `score == clamp(opened×1000 + escaped×1000 + timeLeft×5 + escapeLeft×10 + (100−maxSuspicion)×3 − wrong×30 − keypadWrong×30 − hints×100, 0, 65535)` 이고 `score > 0` (CLEAR만 받으므로 시간 보너스는 늘 붙음) |
| 시간 앞뒤 | `playSec`(일시정지 뺀 플레이 시간, `stats.playMs`)이 `(limit − timeLeft) + (esc − escapeLeft)`와 ±5초 안. 판이 너무 빠르면 (예: 맵 판 60초 미만) 422 TIME |
| 티켓 | §4.6. 없거나 모르는 티켓·쓴 티켓·다른 보드 티켓이면 422 TICKET, 서버 시계로 흐른 시간이 `playSec − 5`보다 짧으면 422 TIME |

- 시간 앞뒤의 정확한 오차와 "너무 빠름" 기준은 P2에서 엔진 코드(`stats.playMs`, 일시정지·인트로 처리)를 보고 정하고, `tests/vectors.json`에 넣습니다.
- 점수식은 `api/rules.py`와 `GameEngine.score()` 두 곳에 있습니다. `tests/vectors.json`을 Java 테스트와 Python 테스트가 같이 읽어 둘이 같은지 확인합니다.

### 4.4 닉네임 규칙

| 규칙 | 값 | 이유 |
|---|---|---|
| 글자 | `A-Z`, `0-9` (대문자로 바꿔 저장) | 보드 글꼴과 텍스트 LCD는 영문·숫자만. 한글은 보드에서 그릴 수 없음 |
| 길이 | 2~10자 | LCD 한 줄 16자 = `NAME: ` + 10자 |
| 예약어 | ADMIN, SYSTEM, NULL, ANON, HQ, GUARD 등 | 사칭 방지 |
| 금칙어 | `blocklist.txt` (영어 + 로마자 한국어 욕설). 숫자를 글자로 바꿔(0→O, 1→I, 3→E, 4→A, 5→S, 7→T, 8→B) 부분 문자열로 검사 | 보드도 같은 파일을 넣어 입력할 때 바로 막음 ("TRY ANOTHER NAME") |
| 뒤처리 | 없음 (숨김·삭제 기능을 두지 않기로 함, 12/11). 금칙어는 보드 입력 때와 서버 저장 때 두 번 막음 | 웹은 보기 전용 |

- 같은 닉네임을 다른 사람이 써도 막지 않습니다 (계정이 없음). 기록판의 "닉네임별 최고"는 닉네임 기준입니다.

### 4.5 속도 제한 (API 안의 메모리 토큰 버킷)

| 대상 | 기준 | 한도 |
|---|---|---|
| 기록 보내기 | 보드 id | 분당 6, 몰아서 20 (오프라인 큐를 한꺼번에 비우는 경우) |
| 티켓 받기 | 보드 id | 분당 6, 몰아서 10 |
| 기록 보내기 | IP 해시 | 분당 30, 몰아서 60 (핫스팟은 통신사 NAT라 여럿이 같은 IP일 수 있음) |
| 기록 보내기 | 전체 | 분당 300 |
| 읽기 API | IP 해시 | 분당 120 |

- 한 판이 몇 분이라 정상 사용은 한도에 닿지 않습니다. 정적 파일은 Caddy가 바로 주고 제한하지 않습니다.

### 4.6 조작 방지와 한계 (12/11 결정: 검사 강화 + 티켓)

판정을 보드가 하므로 **완전히 막을 수는 없습니다.** 완전히 막으려면 서버가 같은 엔진으로 판을 다시 돌려 봐야 하고 (보드가 시드와 입력 기록 전부를 보냄), 이는 12/18 전에는 무리라 P7로 둡니다. 대신 겹겹이 막습니다.

| 층 | 막는 것 | 못 막는 것 |
|---|---|---|
| ① HMAC 서명 | `curl`로 아무 기록 넣기, 전송 중 값 바꾸기, 핫스팟 중간자의 가짜 RECORDS 응답 | APK에서 키를 꺼낸 사람 |
| ② `rid` 중복 | 같은 요청 다시 보내기 | — |
| ③ 점수·시간 검사 (§4.3) | 엉터리 점수(65535 등), 점수와 안 맞는 요소, 시간이 안 맞는 판, 너무 빠른 판 | 규칙에 맞게 꾸민 기록 |
| ④ 판 시작 티켓 (필수) | 한꺼번에 가짜 기록 여러 개 만들기 (한 판마다 서버에 알리고 실제로 그만큼 기다려야 함) | 티켓을 받고 진짜 시간만큼 기다리는 사람 |
| ⑤ 키 나눠 섞기 (§5.5) | APK 문자열 검색으로 키 찾기 | 마음먹고 코드를 읽는 사람 |
| ⑥ 속도 제한 (§4.5) | 도배 | — |

**판 시작 티켓:**

1. 판이 시작될 때 (READY) 보드가 `POST /api/v1/board/ticket` (서명, 본문 `{board, cat}`)을 보냅니다. 게임은 기다리지 않습니다. 판이 끝날 때까지 티켓을 못 받았으면 **그 판은 기록하지 않습니다** (12/11 결정, 결과 화면 `OFFLINE RUN · NOT RECORDED`, 묻지 않음).
2. 서버는 무작위 128비트 티켓을 만들어 `tickets`에 서버 시각과 함께 저장하고, 서명한 응답으로 돌려줍니다.
3. 기록을 보낼 때 `ticket`을 넣습니다. 서버는 같은 `board`·`cat`이고, 아직 안 썼고, 7일 안이며, **서버 시계로 흐른 시간 ≥ `playSec` − 5초**인지 봅니다. 판 도중 연결이 끊겨 큐에 쌓였다가 늦게 가도 됩니다 (흐른 시간은 더 길어질 뿐).
4. 맞으면 저장, 너무 빠르면 422 TIME, 티켓이 틀리면 422 TICKET.
5. 쓴 티켓과 7일 지난 티켓은 지웁니다. 모든 기록이 티켓을 거치므로 ✓ 표시는 따로 두지 않습니다.

- 키에 id(`k1`, `k2`…)를 붙여, 키가 새면 앱을 새로 내며 바꿉니다. `seed`도 받아 두어 나중에 의심스러운 판을 살펴볼 수 있게 합니다.
- 저장소는 비공개(private)지만, 그래도 키는 git에 넣지 않습니다 (§5.5).

### 4.7 DB 스키마

```sql
CREATE TABLE runs (
  id           INTEGER PRIMARY KEY,
  rid          TEXT    NOT NULL UNIQUE,
  board        TEXT    NOT NULL,
  nickname     TEXT    NOT NULL,
  cat          TEXT    NOT NULL CHECK (cat IN ('EASY','HARD','VERSUS','DEMO')),
  outcome      TEXT    NOT NULL CHECK (outcome IN ('CLEAR')),
  score        INTEGER NOT NULL,
  opened INTEGER, escaped INTEGER, time_left INTEGER, escape_left INTEGER,
  max_susp INTEGER, wrong INTEGER, keypad_wrong INTEGER, hints INTEGER, play_sec INTEGER,
  seed INTEGER, app TEXT, rules INTEGER NOT NULL, kid TEXT NOT NULL,
  played_at    INTEGER,                 -- 서버 시각으로 환산한 판 끝 시각 (unix 초)
  received_at  INTEGER NOT NULL,
  ip_hash      TEXT
);
CREATE INDEX runs_rank ON runs (cat, score DESC, play_sec);
CREATE INDEX runs_nick ON runs (nickname);
CREATE INDEX runs_time ON runs (received_at);
CREATE TABLE tickets (ticket TEXT PRIMARY KEY, board TEXT NOT NULL, cat TEXT NOT NULL,
                      issued_at INTEGER NOT NULL);         -- 쓰면 지움
```

- "닉네임별 최고"는 `ROW_NUMBER() OVER (PARTITION BY nickname ORDER BY score DESC, play_sec, id)` (서버의 SQLite 3.37에서 동작 확인).

### 4.8 관리 (SSH로만, 읽기와 백업뿐)

```
sudo -u silentdial python3 /opt/silent-dial/api/admin.py recent 20
... admin.py export > runs.csv
... admin.py backup
```

- 숨김·삭제·차단 명령은 두지 않습니다 (12/11 결정). 웹은 보기 전용입니다.

---

## 5. 보드 앱 변경 (계획만, 승인 뒤 다른 담당이 구현)

> 지금 다른 작업이 `app/`·`docs/`를 고치는 중이라, 그 작업이 합쳐진 뒤에 시작합니다.
> 게임 판정 원칙은 그대로입니다: `GameEngine`은 네트워크를 모르고, `OutputCmd`로 내보내고 `GameEvent`로 결과를 받습니다 ([game-schema.md §3.2](../docs/game-schema.md#32-공유-원칙)).

### 5.1 흐름

```
READY ─▶ OutputCmd.TICKET_FETCH ─▶ RecordSync (뒤에서 티켓 받기, 판 끝까지 없으면 이 판은 기록 안 함)
  ...
CLEAR ─▶ (ENDING) ─▶ RESULT ─▶ "POST TO THE LEDGER?" ─ NO ─▶ 끝 (보내지 않음)
                                     │ YES
                                     ▼
                     안드로이드 키보드로 닉네임 (지난 이름 미리 채움)
                                     │ 확인
                                     ▼
              OutputCmd.RECORD_SUBMIT ─▶ RecordSync 큐 (/sdcard/silentdial/pending.json)
                                                   │ (별도 스레드, 낮은 우선순위, 서명해서 평문 HTTP)
                                                   ▼
                                     서버 응답 → GameEvent.NET_RECORD
                                     (결과 화면 "RANK 3 / 41" 또는 "SAVED, SENDS LATER")
```

- 보내는 판 (12/11 결정): **탈출(CLEAR)한 판만, 판 시작 때 티켓을 받은 판만, 플레이어가 YES를 고를 때만.** 싱글 NORMAL·HIGH, DEMO, VERSUS(도둑 승) 모두. 잡힘·시간 초과는 묻지 않음. 금고만 버전(`MAP_ENABLED=false`)은 보내지 않음.
- 결과 화면은 기다리지 않습니다. 보내기 결과는 오면 한 줄 바뀔 뿐입니다.
- `GameConfig.LEADERBOARD_ENABLED` 스위치를 둡니다. 끄면 닉네임 입력 없이 지금처럼 끝납니다 (발표 직전 문제가 생길 때 대비).

### 5.2 올릴지 묻기와 닉네임 입력 (12/11 결정: 화면 키보드)

- 보드에 터치 화면과 안드로이드 키보드(LatinIME)가 있어 (§1.5) 다이얼 글자판은 만들지 않습니다.
- **묻기:** 결과 화면에 `POST TO THE LEDGER?` 와 터치 버튼 YES / NO. 보드 버튼도 됨: 가운데 = YES, 왼쪽 = NO. 아무것도 안 하면 그대로 결과 화면 (보내지 않음).
- **입력:** YES면 UI 스레드가 닉네임 칸(`EditText`) 하나짜리 대화상자를 띄우고 키보드를 엽니다.
  - `InputType` = 대문자 + 추천 끔 (`TYPE_CLASS_TEXT | TYPE_TEXT_FLAG_CAP_CHARACTERS | TYPE_TEXT_FLAG_NO_SUGGESTIONS`), `InputFilter`로 A-Z·0-9만 받고 소문자는 대문자로, 최대 10자.
  - 지난번 닉네임을 미리 채움 (`/sdcard/silentdial/names.txt`, 최근 3개).
  - 확인 버튼은 2자 이상이고 금칙어가 아닐 때만 켜짐. 금칙어면 칸 아래 `TRY ANOTHER NAME`.
  - 취소 = 보내지 않음. 한글 키보드로 바뀌어 있어도 필터가 영문·숫자만 받음.
- 엔진은 키보드를 모릅니다. UI가 고른 이름을 `GameEvent.nickname(name)` (또는 취소)로 보내고, 엔진이 `RECORD_SUBMIT`을 냅니다. PC·에뮬레이터 시험도 같은 이벤트.
- LCD: 묻기 `POST TO LEDGER?` / `C:YES  L:NO`, 입력 중 `ENTER NAME` / `ON THE SCREEN`.
- 지금의 이니셜 입력(다이얼 A~Z, "아래 = 건너뛰기")은 없앱니다.

### 5.3 보내기 스레드와 오프라인 큐 (`net/RecordSync.java`, 새 파일)

| 항목 | 정한 것 |
|---|---|
| 큐 | 티켓을 받은 판의 기록만. `/sdcard/silentdial/pending.json` (배열, 최대 50건, 넘치면 오래된 것부터 버림). 임시 파일에 쓰고 이름 바꾸기로 원자적 저장. `/sdcard`를 못 쓰면 앱 내부 폴더 |
| 깨우는 때 | 앱 시작, 판 시작(티켓), 새 기록, RECORDS 화면 진입, 실패 뒤 대기 시간 끝 |
| 연결 | `HttpURLConnection`, 연결 4초·읽기 6초, `Connection: close`, 고정 길이 본문. 서명은 보낼 때 (`clientSendMs` 넣고) 계산 |
| 실패 뒤 대기 | 15초 → 30 → 60 → … 최대 5분, 성공하면 처음으로. 429면 `Retry-After` |
| 결과 전달 | `GameEvent.netRecord(rid, status, rank, total)`를 엔진 큐에 넣음 |
| 스레드 | 낮은 우선순위, 엔진·렌더·출력 스레드에서는 네트워크를 절대 하지 않음 |
| 주의 | Android 4.4의 `HttpURLConnection`은 POST를 몰래 다시 보낼 수 있음 → `rid` 중복 처리로 문제없음 |

### 5.4 RECORDS 화면

- 진입하면 `OutputCmd.RECORDS_FETCH` → `RecordSync`가 `GET /api/v1/board/top`을 EASY·HARD 둘 다 받아 서명을 확인하고 `/sdcard/silentdial/top.json`에 저장 → `GameEvent.netTop(목록)`.
- 앱을 켤 때는 캐시 파일을 먼저 읽어 바로 보여 줍니다.
- `cat` 4개(EASY·HARD·VERSUS·DEMO)를 다 받습니다.
- 화면: 제목 `The Ledger` / `RECORDS`, 왼쪽·오른쪽 = NORMAL ↔ HIGH ↔ VERSUS ↔ DEMO, 상위 10개 (순위, 닉네임, 점수). 아래에 `leaderboard.example.com`, 갱신 시각(서버가 KST로 만든 글자 `updatedKst`를 그대로 씀, 보드 시계는 안 씀), 오프라인이면 `OFFLINE · CACHED`, 큐가 있으면 `2 WAITING TO SEND`.
- LCD: 1줄 `RECORDS  NORMAL`, 2줄 `1 VIZ     5181`.

### 5.5 비밀 키와 서버 주소

- `app/leaderboard.properties` (git에 안 넣음, `.gitignore`에 추가)와 `app/leaderboard.properties.example` (값 없이 이름만, git에 넣음). `vib.properties.example`과 같은 방식입니다.
  ```
  url=http://leaderboard.example.com
  kid=k1
  key=<64자 hex>
  ```
- **키는 나눠 섞어 넣습니다 (12/11 결정).** `build.sh`가 빌드 때 무작위 32바이트 `mask`를 만들고, `key XOR mask`와 `mask`를 서로 다른 두 곳(자바 상수 배열과 `assets/` 파일)에 넣습니다. 앱은 쓸 때만 합쳐 키를 만듭니다. APK 문자열 검색으로는 키가 보이지 않지만, 마음먹고 코드를 읽으면 꺼낼 수 있습니다 (§4.6).
- 키 원문(hex)은 APK 어디에도 그대로 들어가지 않습니다. `leaderboard.properties`는 빌드하는 PC에만 둡니다.
- `build.sh`가 서버 주소·kid를 `assets/leaderboard.properties`로, `web-server/api/blocklist.txt`를 `assets/blocklist.txt`로 복사. 파일이 없으면 기록판 기능이 꺼진 채 빌드 (경고 한 줄).
- 키는 서버 `bootstrap.sh`가 만들고, 사용자가 한 번 `ssh … sudo cat`으로 받아 로컬 파일에 넣습니다. 빌드하는 팀원에게는 따로 전합니다 (12/11 결정).

### 5.6 바뀌는 파일 (EEPROM 걷어내기 포함)

코드:

| 파일 | 바뀌는 것 |
|---|---|
| `core/Ranking.java` | **삭제.** 대신 `core/Record.java` (판 기록, `toJson`), `core/Leaderboard.java` (받아 온 목록 줄), `core/Names.java` (닉네임 검사, 금칙어) |
| `core/GameEngine.java` | `ranking`·`rankEntry`·`initials`·`currentLetter()`·`resultPress`·`saveRank`(EEPROM_SAVE) → CLEAR 뒤 묻기, 닉네임 이벤트, `TICKET_FETCH`·`RECORD_SUBMIT`. `finish()`의 `ranking.qualifies` 조건 없앰. 생성자 인자 `Ranking` → `Leaderboard`(캐시) + 기억한 닉네임. RANKING·RESULT LCD 글자 (`RANKING TOP 5`, `NAME:`), 스냅샷 채우기 |
| `core/OutputCmd.java` | `EEPROM_SAVE`·`eepromSave()` 삭제, `TICKET_FETCH`·`RECORD_SUBMIT`·`RECORDS_FETCH`·`NAME_PROMPT` 추가 |
| `core/GameEvent.java` | `NICKNAME`, `NET_RECORD`, `NET_TOP` 추가 |
| `core/RenderSnapshot.java` | `rankEntry`·`initials`·`currentLetter`·`ranking` → `askPost`·`nickname`·`leaderboard`·`submitState`·`myRank`·`pendingCount` |
| `core/Types.java` | `Difficulty` 주석의 "EEPROM flags" 설명 정리 (`code`는 남겨도 됨) |
| `hw/Hub.java` | 시작할 때 `Ranking.decode(Native.eepromRead…)` 삭제, `EepromWorker` 삭제, `RECORD_SUBMIT`·`RECORDS_FETCH`를 `RecordSync`로 넘김, 맨 위 스레드 그림 주석 |
| `hw/Native.java`, `jni/JNIDriver.c` | `eepromRead`·`eepromWrite`, `D_EEPROM`, `/dev/sm9_eeprom` 열기 삭제 → **`libsilentdial.so` 다시 빌드** |
| `gfx/Overlay.java` | RESULT의 이니셜 3칸 → `POST TO THE LEDGER?` YES/NO·보내기 상태 줄, RANKING 화면 → 난이도 탭·캐시 표시, 바뀜 감지 키 목록 |
| `sfx/AudioDirector.java` | 이니셜 입력 소리(`lInitials`, `lRank`) → 닉네임 입력 기준으로 |
| `MainActivity.java` | `RecordSync` 만들고 멈추기, `NAME_PROMPT`를 받으면 닉네임 대화상자 (키보드) |
| `net/RecordSync.java` (새 파일) | §5.3, §5.4 |
| `AndroidManifest.xml` | `WRITE_EXTERNAL_STORAGE` 추가 (`/sdcard/silentdial/`에 쓰기). `INTERNET`은 이미 있음 |
| `build.sh`, `.gitignore` | §5.5 |
| `test/…/CoreTest.java` | `rankingCodec` → 기록 JSON·점수 벡터·닉네임 규칙 테스트, 이니셜 입력 테스트(`EEPROM_SAVE` 확인) → 닉네임 입력·`RECORD_SUBMIT` |
| `test/…/VersusTest.java`, `MapTest.java`, `AudioTest.java` | 대전·데모도 CLEAR면 묻기, 잡힘·시간 초과는 안 물음, 금고만 버전은 안 보냄, 소리 테스트 갱신 |

문서:

| 파일 | 바뀌는 곳 |
|---|---|
| `docs/game-schema.md` | §4.2 `EEPROM_SAVE` 줄, §4.3 `MSG_RANK_INPUT`, §5.1 그림의 "이니셜 입력", §5.6 "난이도는 랭킹에 같이 저장", §5.14 EEPROM 줄, §5.15 "EEPROM 난이도 코드", **§6 전체 → "온라인 기록"** (이 문서로 연결), §7.4 JNI eeprom 줄, §8.1 RESULT 열과 "이니셜 글자" 줄. §10 점검 표의 EEPROM 줄은 기록으로 남김 |
| `docs/project-overview.md` | 기록 저장 설명, 장치 표의 EEPROM 줄, 구조 그림, 일정 표 |
| `docs/story.md` | 결과 단계의 "이니셜 입력, EEPROM 랭킹 저장" |
| `docs/upgrade.md` | "EEPROM 코드 EASY=0, HARD=2" |
| `docs/reference/README.md`, `docs/reference/storyboard.md` | 결과 화면 설명의 "이니셜 3칸", "EEPROM 랭킹 저장" |
| `app/README.md` | 장치 사용 설명, 설치 문단의 "랭킹은 EEPROM", 클래스 목록의 `Ranking`·EEPROM 작업자 |
| `board-check/` | 그대로 (하드웨어 점검 기록이고 `sm9check eeprom`은 점검 도구) |

### 5.7 시험

| 무엇 | 어떻게 |
|---|---|
| 규칙 (PC) | `sh app/test.sh`: 점수·시간 벡터, 닉네임, 묻기·입력 흐름, 종류별(`cat`) 보내기 조건 |
| 서명 맞추기 | `tests/vectors.json`을 Java·Python 테스트가 같이 씀 |
| Android 4.4 통신 | KitKat VM(Android-x86 4.4, QEMU)에서 실제 서버로 보내기, 서버를 끈 채 큐 쌓기 → 켜고 비워지는지 |
| 보드 | 키보드 대화상자가 게임 화면 위에 뜨고 닫히는지, 폰 핫스팟에 붙여 한 판 → 웹 페이지에 뜨는지, 핫스팟 끄고 한 판 → 다시 켜면 올라가는지, 앱 지우고 다시 깔아도 큐·board id 유지 |

---

## 6. 기록판 웹 페이지 (`site/`)

| 항목 | 정한 것 |
|---|---|
| 성격 | **보기 전용** (숨김·삭제·관리 화면 없음). 그만큼 **공들여 꾸밈**: 게임의 저택·금고 분위기를 그대로, 발표 때 화면에 띄워도 보기 좋게 |
| 첫 화면 | 제목 `SILENT DIAL`, 부제 `The Ledger` (게임의 "마스터 장부"). 종류 탭 NORMAL · HIGH · VERSUS · DEMO, 보기 전환 `BEST PER NAME`(기본) / `ALL RUNS` / `TODAY` |
| 표 | 순위 · 닉네임 · 점수 · 걸린 시간 m:ss · 남긴 시간 · 힌트 수 · 언제 (브라우저 현지 시각, "2시간 전" 식) |
| 그 밖 | 머리에 통계 (기록 수, 사람 수, 오늘 기록 수), 아래에 최근 기록 10개 (종류 표시), 닉네임을 누르면 개인 화면 `#/p/VIZ` (종류별 최고, 최근 20판) |
| 꾸밈 | 장부 종이 질감 대신 어두운 바탕에 황동 선, 1~3위 황동 마름모와 살짝 빛남, 새 기록이 들어오면 그 줄이 한 번 금빛으로 번짐, 숫자는 금고 다이얼처럼 고정폭. 움직임은 `prefers-reduced-motion`이면 끔. P4에서 폰·PC 화면 캡처로 모양 확인 |
| 빈 화면 | `No one has signed the ledger yet.` |
| 갱신 | 화면이 보일 때만 30초마다 (`visibilitychange`), "updated hh:mm:ss" |
| 모양 | 폰 화면(`app/web/style.css`)과 같은 팔레트·글꼴: 배경 `#0b0a09`, 잉크 `#eae4d6`, 황동 `#d4a85a`, 빨강 `#e0533c`, 황동 머리카락 선과 마름모. 제목 Cormorant Garamond, 글자 Barlow Condensed, 숫자 IBM Plex Mono. 1~3위는 황동 마름모 |
| 배치 | 폰 세로 먼저 (한 열, 탭은 위에 붙음), PC는 가운데 최대 760px |
| 기술 | `index.html` + `app.js` + `style.css`, 라이브러리·CDN·쿠키·분석 없음. 글꼴은 `app/fonts`의 TTF를 배포 때 복사 (OFL 라이선스 파일도 같이), 오래 캐시. CSP는 `'self'`만 |
| 글꼴 크기 | Cormorant TTF가 약 1MB. gzip·zstd로 줄이고 `font-display: swap`으로 글자 먼저 보임. 더 줄이려면 Mac에서 fonttools로 라틴 글자만 남기기 (fonttools 설치는 P4 때 다시 묻고 결정) |
| 공유 | `og:title`, `og:image` (카카오톡 링크 미리보기용 정적 그림 1장) |
| 접근성 | 진짜 `<table>`, 탭은 `aria-selected`, `prefers-reduced-motion`이면 움직임 끔 |
| 말 | 영어 (게임 화면과 같게, 12/11 결정) |

---

## 7. DNS와 Cloudflare 프록시 (12/11: 프록시 켬)

- 사용자가 12/11에 `silent-dial` A 레코드를 **프록시 켬(주황 구름)**으로 등록했습니다. `dig`는 Cloudflare 주소(172.67.x, 104.21.x)를 주고, 평문 HTTP도 HTTPS로 넘기지 않고 받는 것을 확인했습니다 (서버가 아직 없어 523).
- 처음 계획은 DNS only였습니다. 깨질 곳을 줄이려는 것이었고, 아래를 지키면 프록시로도 됩니다. 프록시를 쓰면 디도스 보호와 서버 IP 가리기(아래 방화벽과 함께)를 얻습니다.

**Cloudflare 설정 (사용자, 대시보드 → example.com):**

| 설정 | 값 | 이유 |
|---|---|---|
| SSL/TLS → 모드 | **Full (strict)** | Flexible이면 Cloudflare가 서버에 평문으로 붙고 Caddy가 HTTPS로 넘겨 무한 리다이렉트 |
| SSL/TLS → Edge → Always Use HTTPS | **끔** (지금 꺼져 있음, 12/11 확인) | 켜면 보드의 평문 요청이 HTTPS로 넘겨져 Android 4.4에서 실패. 켜야 한다면 `/api/v1/board/*`를 빼는 규칙 |
| Security → Bots (Bot Fight Mode), Under Attack 모드 | 끄거나, WAF 사용자 규칙으로 `/api/v1/board/*` 건너뜀 | 보드는 자바스크립트 확인 화면을 풀 수 없음 |
| 캐시 | 기본 (API는 `Cache-Control`대로, `/api/v1/board/*`는 `no-store`) | 보드 응답 서명이 캐시로 섞이지 않게 |
| AAAA | 넣지 않음 | VM에 IPv6 없음 (Cloudflare가 방문자 IPv6는 알아서 받음) |

- 확인: `curl -sI http://leaderboard.example.com/api/v1/health` 가 308이 아니라 API 응답이어야 합니다.
- 나중에 보드에서 HTTPS를 쓰고 싶으면 (§3) Cloudflare 가장자리 인증서와 Android 4.4가 맞는지 KitKat VM에서 먼저 봅니다. 지금은 평문 + 서명으로 충분합니다 (키는 어느 쪽이든 보드 밖으로 나가지 않음).

## 8. 보안·운영 기본

| 항목 | 할 일 | 누가 |
|---|---|---|
| OCI 보안 목록 (또는 NSG) | 수신 규칙 추가: TCP 80, TCP 443, 출발지 `0.0.0.0/0`, 상태 유지(stateful). 다른 포트는 열지 않음. (출발지를 Cloudflare 대역으로 좁히는 일은 VM iptables에서 함) | **사용자 (OCI 콘솔: 네트워킹 → VCN → 서브넷 → 보안 목록)** |
| VM iptables | 80/443을 **Cloudflare IPv4 대역에서만** 받음: 대역마다 `iptables -I INPUT 5 -p tcp -s <대역> -m multiport --dports 80,443 -m state --state NEW -j ACCEPT` (REJECT 줄 앞) → `netfilter-persistent save`. 대역 목록은 `deploy/cloudflare-ips.txt` (cloudflare.com/ips-v4에서 받아 저장소에 둠). 서버 IP로 바로 오는 공격은 막힘 | bootstrap.sh (승인 뒤) |
| ufw | 켜지 않음 (OCI 이미지의 iptables 규칙과 겹침) | — |
| 밖에 열리는 것 | 22 (SSH, 키만), 80, 443뿐. API는 127.0.0.1:8700 | — |
| rpcbind (111) | 지금 iptables·보안 목록에 막혀 있음. 쓰지 않으므로 끄기를 제안 (선택) | bootstrap.sh (승인 뒤) |
| 스왑 | 1GB 스왑 파일 (선택) | bootstrap.sh (승인 뒤) |
| SSH 강화 | 이번 범위 밖. 이미 비밀번호 로그인은 꺼져 있음 | — |
| 업데이트 | `unattended-upgrades` 그대로 (보안 패치 자동). Caddy도 apt로 같이 업데이트 | — |
| 인증서 | Caddy가 자동 발급·갱신 (Cloudflare를 거친 HTTP-01). **80/443이 열린 뒤에** Caddy를 켬 (일찍 켜면 Let's Encrypt 실패 한도에 걸릴 수 있음) | — |
| Always Free 회수 | 계정 종류는 확인 전. **Always Free라고 보고** 백업을 배포할 때마다 Mac으로도 가져옴. 이 VM(`test-vnic`)을 계속 씀 | — |

---

## 9. 단계

| 단계 | 할 일 | 누가 | 승인·사용자 조치 | 끝 기준 |
|---|---|---|---|---|
| **P0** | 이 계획 확인, 열린 질문 답 (§10, 12/11 반영) | 사용자 | **계획 승인** | — |
| **P1** | ① Cloudflare A 레코드 (12/11 됨, 프록시) + SSL 모드 Full (strict)·봇 차단 예외 (§7) ② OCI 보안 목록 80/443 (§8) ③ `chmod 600 ~/.ssh/server.key` | 사용자 | **사용자 조치** | `dig`가 Cloudflare 주소를 줌 (됨) |
| **P2** | 서버 코드: `api/`, `deploy/`, `scripts/`, `tests/` (저장소 안에서만) | 에이전트 | 없음 (서버 안 건드림). PR로 리뷰 | `python3 -m unittest` 통과, Mac에서 로컬 실행·`curl` 확인 |
| **P3** | 서버 설치·첫 배포: `bootstrap.sh` (Caddy 공식 apt 저장소 추가·설치, `silentdial` 사용자·폴더, iptables 80/443 저장, 비밀 값 생성, systemd 등록, 선택: 스왑·rpcbind) → `deploy.sh` | 에이전트 (SSH) | **서버 변경 승인** (설치 목록을 보여 드리고 시작) | 인증서 발급, `https://` 200, 평문 `/api/v1/board/*` 응답, 그 밖 평문은 308, 서명 없는 기록 → 401, 서명했지만 점수가 틀린 기록 → 422 (서명 확인 통과, DB에 안 남음), 티켓 발급 200. 진짜 저장 시험은 로컬 테스트와 P5 보드 판으로 (숨김 기능이 없으므로 서버에 시험 기록을 남기지 않음) |
| **P4** | 기록판 페이지 `site/` | 에이전트 | 모양 확인 (폰·PC 화면 캡처) | 폰·PC에서 보임, 빈 화면·목록·개인 화면 |
| **P5** | 보드 앱 (§5) | 다른 담당 | 키 전달 (§5.5, 12/11 결정) | `app/test.sh`, KitKat VM, 보드 + 핫스팟 (§5.7) |
| **P6** | 운영: 백업 타이머, `backup-pull.sh`, `web-server/README.md`, 복원 연습 1회 | 에이전트 | 없음 | 복원한 DB로 페이지가 같게 보임 |
| P7 (선택) | 서버 재생 검증 (§4.6), Cloudflare 프록시, TLS 핀 (§3.2 B), HSTS | — | 각각 승인 | — |

- 일정: 발표가 12/18이므로 P1~P4는 12/13까지, P5는 12/15까지, 12/16부터 앱은 고정을 제안합니다. 서버가 죽어도 게임은 그대로 돌고 기록만 큐에 쌓입니다. 급하면 `LEADERBOARD_ENABLED=false`.
- P2·P4(서버 쪽)와 P5(보드 쪽)는 §4의 약속만 지키면 동시에 진행할 수 있습니다.

---

## 10. 결정 (12/11, 사용자 답)

| # | 질문 | 결정 |
|---|---|---|
| 1 | 어떤 판을 올리나 | **탈출(CLEAR)한 판만.** 탈출하면 "기록판에 올릴까요?"를 묻고, YES면 닉네임과 함께 올림 |
| 2 | 기록판 기본 보기 | 닉네임별 최고 (`ALL RUNS`, `TODAY`로 전환) |
| 3 | 닉네임 글자 | 2~10자, `A-Z 0-9` |
| 4 | 입력 방식 | **보드 터치 화면의 안드로이드 키보드** (보드에 LatinIME 있음 확인). 다이얼 글자판은 안 만듦 |
| 5 | 금고만 버전 판 | 보내지 않음 |
| 6 | DEMO·VERSUS 판 | **올림** (CLEAR만). 웹에서 탭을 따로 (NORMAL · HIGH · VERSUS · DEMO) |
| 7 | EEPROM 옛 Top 5 | 버림 |
| 8 | 페이지 말 | 영어 |
| 9 | 관리 | **숨김·삭제 기능 넣지 않음.** 웹은 보기 전용, 대신 예쁘게 |
| 10 | OCI 계정 | 답 없음 → Always Free라고 보고 Mac으로도 백업. 이 VM 계속 씀 |
| 11 | Cloudflare | **프록시 켬 (주황 구름)**, 사용자가 등록함. SSL Full (strict), Always Use HTTPS 끔, 보드 경로 봇 차단 예외, 서버는 Cloudflare 대역만 받음 (§7, §8) |
| 11-1 | 보드도 HTTPS로? | 아니오. 키는 HTTP·HTTPS 어느 쪽이든 보내지 않고 서명값만 감. 평문 + 서명 유지 (§3) |
| 12 | HMAC 키 전달 | 서버에서 만들고 손으로 전달. 빌드 PC에만 둠 |
| 12-1 | 키를 APK에 넣는 법 | **나눠서 XOR로 섞어 넣음** (§5.5) |
| 12-2 | 기록 조작 방지 | **검사 강화 + 판 시작 티켓** (§4.6). 서버 재생 검증은 P7 |
| 12-3 | 오프라인으로 시작한 판 | **기록하지 않음.** 티켓 필수 |
| 13 | TODAY 탭 | 넣음 |
| 14 | 서버 선택 항목 (Caddy 공식 apt 저장소, 스왑 1GB, rpcbind 끄기) | 답 없음 → 추천대로 셋 다 하는 것으로 계획. **P3에서 서버를 바꾸기 전에 목록을 보여 드리고 다시 승인받음** |
| 15 | Mac에 fonttools | 답 없음 → P4 때 다시 묻고 결정. 없어도 동작함 |
