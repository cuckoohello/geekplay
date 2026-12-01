#!/system/bin/sh
BASE=${0%/*}
hash_file() {
  if [ -f "$1" ]; then
    output=$(busybox sha256sum "$1" 2>/dev/null) || return 0
    set -- $output
    [ "$#" -gt 0 ] && echo "$1"
  fi
}
origin=
options=
count=0
while read dev point fstype opts rest; do
  if [ "$point" = "/system" ]; then
    origin="$dev"
    options="$opts"
    count=$((count + 1))
  fi
done < /proc/mounts
echo "id=$(/system/bin/id 2>/dev/null)"
echo "mount_count=$count"
echo "mount_source=$origin"
echo "mount_options=$options"
echo "service=$(/system/bin/getprop init.svc.gocsdk)"
echo "system_sha=$(hash_file /system/bin/gocsdk)"
if [ -f /system/bin/gocsdk.original ]; then
  echo 'backup_exists=yes'
else
  echo 'backup_exists=no'
fi
echo "backup_sha=$(hash_file /system/bin/gocsdk.original)"
echo "candidate_sha=$(hash_file "$BASE/gocsdk-spp-unified-v3")"
if busybox grep -q 'goc_spp' /proc/net/unix 2>/dev/null; then
  echo 'spp_listener=yes'
else
  echo 'spp_listener=no'
fi
