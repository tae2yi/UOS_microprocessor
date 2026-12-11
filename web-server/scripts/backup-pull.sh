#!/bin/sh
# 서버의 매일 백업을 Mac으로 (PLAN.md §2.7). 저장소 어디서든: sh web-server/scripts/backup-pull.sh
# 서버에서 지금 백업을 하나 더 만든 뒤, 백업 폴더 전체를 ~/silent-dial-backups/ 로 맞춰 가져옵니다 (Mac 쪽은 지우지 않음).
set -eu
SSH_KEY="${SSH_KEY:-$HOME/.ssh/mac-test-oci.key}"
SD_HOST="${SD_HOST:-ubuntu@158.179.193.156}"
DEST="${SD_BACKUP_LOCAL:-$HOME/silent-dial-backups}"
SSH="ssh -i $SSH_KEY -o IdentitiesOnly=yes -o ConnectTimeout=10"
mkdir -p "$DEST"
$SSH "$SD_HOST" 'sudo -u silentdial python3 /opt/silent-dial/api/admin.py backup >/dev/null &&
    sudo install -d -o ubuntu -m 0700 /tmp/sd-pull && sudo rsync -a --delete /var/backups/silent-dial/ /tmp/sd-pull/ &&
    sudo chown -R ubuntu /tmp/sd-pull'
rsync -a -e "$SSH" "$SD_HOST:/tmp/sd-pull/" "$DEST/"
$SSH "$SD_HOST" 'rm -rf /tmp/sd-pull'
echo "$DEST: $(ls "$DEST" | wc -l | tr -d ' ')개, 최신 $(ls "$DEST" | tail -1)"
