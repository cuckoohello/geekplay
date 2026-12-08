#!/system/bin/sh
set -u
BASE=${0%/*}
ACTION=$1
EXPECTED_CURRENT_SHA=$2
MODE=${3:-standard}
TARGET=/system/bin/gocsdk
BACKUP=/system/bin/gocsdk.original
ROLLBACK="$BASE/gocsdk-operation-rollback"
CANDIDATE="$BASE/gocsdk-spp-unified-v3"
STATE="$BASE/firmware-state"
HANDOFF_FILE="$BASE/temporary-handoff"
INSTALL_CLAIM="$BASE/temporary-install-claim"
CANDIDATE_SHA=ae95232d38356f335d86250b77a4f7728f4d73164ec3565226cf1b3a3e2a1bd9
ORIGIN=
OPTIONS=
RW=0
STOPPED=0
STARTED=0
REPLACED=0
ROLLBACK_SOURCE=
ERROR=operation-failed
ACTIVE_STAGE=validating
FAILED_STAGE=validating

write_state() {
  if [ "$1" != "failed" ]; then
    ACTIVE_STAGE="$1"
  fi
  {
    echo "action=$ACTION"
    echo "stage=$1"
    echo "last_stage=$ACTIVE_STAGE"
    echo "detail=$2"
  } > "$STATE.new"
  chmod 644 "$STATE.new" 2>/dev/null || true
  mv -f "$STATE.new" "$STATE"
}
fail() {
  FAILED_STAGE="$ACTIVE_STAGE"
  ERROR="$1"
  echo "error=$1"
  exit 1
}
hash_file() {
  output=$(busybox sha256sum "$1" 2>/dev/null) || return 0
  set -- $output
  [ "$#" -gt 0 ] && echo "$1"
}
read_mount() {
  ORIGIN=
  OPTIONS=
  COUNT=0
  while read dev point fstype opts rest; do
    if [ "$point" = "/system" ]; then
      ORIGIN="$dev"
      OPTIONS="$opts"
      COUNT=$((COUNT + 1))
    fi
  done < /proc/mounts
  [ "$COUNT" -eq 1 ] || fail system-mount-entry-not-unique
  case "$ORIGIN" in /dev/*) ;; *) fail system-mount-source-invalid ;; esac
}
mount_has() {
  read_mount
  case ",$OPTIONS," in *,"$1",*) return 0 ;; *) return 1 ;; esac
}
remount_rw() {
  read_mount
  mount -o remount,rw "$ORIGIN" /system || fail remount-rw-failed
  mount_has rw || fail remount-rw-not-observed
  RW=1
}
remount_ro() {
  [ "$RW" -eq 1 ] || return 0
  sync
  mount -o remount,ro "$ORIGIN" /system || return 1
  mount_has ro || return 1
  RW=0
}
pids_for_exe() {
  for proc in /proc/[0-9]*; do
    exe=$(busybox readlink "$proc/exe" 2>/dev/null)
    if [ "$exe" = "$1" ] || [ "$exe" = "$1 (deleted)" ]; then
      echo "${proc##*/}"
    fi
  done
}
has_process() {
  [ -n "$(pids_for_exe "$1")" ]
}
has_foreign_goc() {
  for proc in /proc/[0-9]*; do
    exe=$(busybox readlink "$proc/exe" 2>/dev/null)
    case "$exe" in
      ""|"$TARGET"|"$TARGET (deleted)"|\
        "$CANDIDATE"|"$CANDIDATE (deleted)") ;;
      */gocsdk*) return 0 ;;
    esac
  done
  return 1
}
wait_stopped() {
  attempt=0
  while has_process "$TARGET" && [ "$attempt" -lt 12 ]; do
    attempt=$((attempt + 1))
    sleep 1
  done
  ! has_process "$TARGET"
}
wait_candidate_stopped() {
  attempt=0
  while has_process "$CANDIDATE" && [ "$attempt" -lt 15 ]; do
    attempt=$((attempt + 1))
    sleep 1
  done
  ! has_process "$CANDIDATE"
}
wait_started() {
  attempt=0
  while [ "$attempt" -lt 15 ]; do
    if [ "$(/system/bin/getprop init.svc.gocsdk)" = "running" ] &&
      has_process "$TARGET"; then
      return 0
    fi
    attempt=$((attempt + 1))
    sleep 1
  done
  return 1
}
has_spp_listener() {
  busybox grep -q 'goc_spp' /proc/net/unix 2>/dev/null
}
wait_spp_listener() {
  attempt=0
  while [ "$attempt" -lt 20 ]; do
    has_spp_listener && return 0
    attempt=$((attempt + 1))
    sleep 1
  done
  return 1
}
reboot_after_listener_timeout() {
  write_state completed installed-rebooting
  REPLACED=0
  STARTED=0
  STOPPED=0
  ROLLBACK_SOURCE=
  rm -f "$ROLLBACK" "$ROLLBACK.new"
  rm -f "$BASE/maintenance-state"
  sync
  trap - 0 1 2 15
  if [ -x /system/bin/reboot ]; then
    /system/bin/reboot >/dev/null 2>&1
  fi
  /system/bin/setprop sys.powerctl reboot >/dev/null 2>&1
  sleep 15
  write_state failed installed-spp-listener-timeout-reboot-failed
  exit 1
}
install_file() {
  source="$1"
  expected="$2"
  write_state copying-target "$ACTION"
  cp "$source" "$TARGET.new" || fail target-copy-failed
  chown 0:0 "$TARGET.new" || fail target-chown-failed
  chmod 700 "$TARGET.new" || fail target-chmod-failed
  write_state verifying-target staging
  [ "$(hash_file "$TARGET.new")" = "$expected" ] ||
    fail target-staging-hash-mismatch
  mv -f "$TARGET.new" "$TARGET" || fail target-move-failed
  REPLACED=1
  sync
  write_state verifying-target installed-file
  [ "$(hash_file "$TARGET")" = "$expected" ] ||
    fail target-final-hash-mismatch
}
cleanup() {
  rc=$?
  trap - 0 1 2 15
  if [ "$MODE" = "handoff" ] && has_process "$CANDIDATE"; then
    wait_candidate_stopped || {
      ERROR=handoff-candidate-still-running
      FAILED_STAGE=stopping-service
      rc=1
    }
  fi
  if [ "$rc" -ne 0 ] && [ "$REPLACED" -eq 1 ] &&
    [ -n "$ROLLBACK_SOURCE" ]; then
    write_state rolling-back "$ERROR"
    if [ "$STARTED" -eq 1 ]; then
      if /system/bin/stop gocsdk >/dev/null 2>&1 && wait_stopped; then
        STARTED=0
        STOPPED=1
      else
        ERROR=rollback-system-stop-failed
        FAILED_STAGE=rolling-back
        rc=1
      fi
    fi
    if [ "$STARTED" -eq 0 ]; then
      if [ "$RW" -ne 1 ]; then
        if mount -o remount,rw "$ORIGIN" /system >/dev/null 2>&1; then
          RW=1
        else
          ERROR=rollback-remount-rw-failed
          FAILED_STAGE=rolling-back
          rc=1
        fi
      fi
      if [ "$RW" -eq 1 ]; then
        if cp "$ROLLBACK_SOURCE" "$TARGET.rollback" >/dev/null 2>&1 &&
          chown 0:0 "$TARGET.rollback" >/dev/null 2>&1 &&
          chmod 700 "$TARGET.rollback" >/dev/null 2>&1 &&
          mv -f "$TARGET.rollback" "$TARGET" >/dev/null 2>&1; then
          sync
          if [ "$(hash_file "$TARGET")" != "$CURRENT_SHA" ]; then
            ERROR=rollback-final-hash-mismatch
            FAILED_STAGE=rolling-back
            rc=1
          fi
        else
          ERROR=rollback-target-restore-failed
          FAILED_STAGE=rolling-back
          rc=1
        fi
      fi
    fi
  fi
  if [ "$RW" -eq 1 ]; then
    rm -f "$TARGET.new" "$TARGET.rollback" "$BACKUP.new"
    if ! remount_ro; then
      ERROR=cleanup-remount-ro-failed
      FAILED_STAGE=remounting-ro
      rc=1
    fi
  fi
  if [ "$STOPPED" -eq 1 ]; then
    if ! /system/bin/start gocsdk >/dev/null 2>&1 || ! wait_started; then
      ERROR=cleanup-system-restart-failed
      FAILED_STAGE=starting-service
      rc=1
    fi
  fi
  rm -f "$ROLLBACK" "$ROLLBACK.new" \
    "$HANDOFF_FILE" "$INSTALL_CLAIM"
  if [ "$rc" -ne 0 ]; then
    ACTIVE_STAGE="$FAILED_STAGE"
    write_state failed "$ERROR"
  fi
  exit "$rc"
}
trap cleanup 0 1 2 15

write_state validating current-system
CURRENT_SHA=$(hash_file "$TARGET")
[ -n "$CURRENT_SHA" ] || fail current-system-goc-unreadable
[ "$CURRENT_SHA" = "$EXPECTED_CURRENT_SHA" ] ||
  fail current-system-goc-changed
BACKUP_EXISTS=0
BACKUP_SHA=
if [ -f "$BACKUP" ]; then
  BACKUP_EXISTS=1
  BACKUP_SHA=$(hash_file "$BACKUP")
  [ -n "$BACKUP_SHA" ] || fail backup-hash-unreadable
fi
! has_foreign_goc || fail foreign-goc-running
case "$MODE" in
  standard|handoff) ;;
  *) fail invalid-install-mode ;;
esac
if [ "$ACTION" != "install" ] && [ "$MODE" = "handoff" ]; then
  fail invalid-install-mode
fi

case "$ACTION" in
  install)
    [ "$(hash_file "$CANDIDATE")" = "$CANDIDATE_SHA" ] ||
      fail candidate-payload-hash-mismatch
    [ "$CURRENT_SHA" != "$CANDIDATE_SHA" ] || fail candidate-already-installed
    SOURCE="$CANDIDATE"
    EXPECTED="$CANDIDATE_SHA"
    ;;
  restore)
    [ "$BACKUP_EXISTS" -eq 1 ] || fail backup-missing
    SOURCE="$BACKUP"
    EXPECTED="$BACKUP_SHA"
    ;;
  *) fail invalid-operation ;;
esac

write_state preparing-rollback current-system
cp -p "$TARGET" "$ROLLBACK.new" || fail rollback-copy-failed
[ "$(hash_file "$ROLLBACK.new")" = "$CURRENT_SHA" ] ||
  fail rollback-copy-hash-mismatch
mv -f "$ROLLBACK.new" "$ROLLBACK" || fail rollback-move-failed
ROLLBACK_SOURCE="$ROLLBACK"
write_state remounting-rw system
remount_rw
if [ "$ACTION" = "install" ]; then
  if [ "$BACKUP_EXISTS" -eq 0 ]; then
    write_state backing-up original-system
    cp -p "$TARGET" "$BACKUP.new" || fail backup-copy-failed
    [ "$(hash_file "$BACKUP.new")" = "$CURRENT_SHA" ] ||
      fail backup-copy-hash-mismatch
    mv "$BACKUP.new" "$BACKUP" || fail backup-move-failed
    sync
  fi
fi
write_state stopping-service gocsdk
if [ "$MODE" = "handoff" ]; then
  has_process "$CANDIDATE" || fail handoff-candidate-not-running
  ! has_process "$TARGET" || fail handoff-system-process-running
  STOPPED=1
  echo install > "$INSTALL_CLAIM"
  wait_candidate_stopped || fail handoff-candidate-still-running
else
  ! has_process "$CANDIDATE" || fail candidate-process-already-running
  /system/bin/stop gocsdk || fail system-stop-failed
  STOPPED=1
  wait_stopped || fail system-process-still-running
fi
install_file "$SOURCE" "$EXPECTED"
write_state remounting-ro system
remount_ro || fail remount-ro-failed
write_state starting-service gocsdk
/system/bin/start gocsdk || fail system-start-failed
STARTED=1
STOPPED=0
write_state verifying-service gocsdk
wait_started || fail system-start-not-observed
if [ "$ACTION" = "install" ]; then
  wait_spp_listener || reboot_after_listener_timeout
  write_state completed installed
  echo 'result=installed'
else
  write_state completed restored
  echo 'result=restored'
fi
STARTED=0
exit 0
