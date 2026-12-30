#!/bin/bash
# Drives Shardly on the emulator with the VPN-only switch on: no VPN, VPN, VPN lost, VPN back.
set -u
W=$PWD/vpntest
OUT=$PWD/vpnout
mkdir -p "$OUT"
APP=com.bspblueprint.swiftget
/usr/bin/python3 "$W/host.py" "$OUT" > "$OUT/host.log" 2>&1 &
sleep 5
adb install -g "$W/fakevpn.apk"
adb install -g app/build/outputs/apk/debug/*.apk
adb shell appops set test.vpn ACTIVATE_VPN allow
adb root; sleep 5
# The list as if a .torrent had been added, with VPN-only already on.
HASH=$(/usr/bin/python3 -c "import libtorrent as lt;print(lt.torrent_info('$OUT/test.torrent').info_hash())")
cat > "$OUT/downloads.json" <<J
{"items":[{"id":1,"kind":"TORRENT","url":"shardly-test.bin","fileName":"shardly-test.bin","status":"QUEUED","infoHash":"$HASH","torrentFile":"/data/user/0/$APP/files/torrent-files/1.torrent"}],"settings":{"vpnOnlyTorrents":true,"autoCheckUpdates":false},"nextId":2}
J
adb push "$OUT/downloads.json" /data/local/tmp/downloads.json
adb push "$OUT/test.torrent" /data/local/tmp/1.torrent
adb shell "run-as $APP sh -c 'mkdir -p files/torrent-files && cp /data/local/tmp/downloads.json files/ && cp /data/local/tmp/1.torrent files/torrent-files/'"
state() { adb shell "run-as $APP cat files/downloads.json" | python3 -c 'import json,sys;i=json.load(sys.stdin)["items"][0];print(i["status"],i.get("downloaded"),i.get("peers"),i.get("error"))'; }
shot() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | grep -o 'text="[^"]*"' | grep -v 'text=""' | tr '\n' ' '; echo; adb exec-out screencap -p > "$OUT/$1.png"; }
# Everything leaving the emulator's own network cards towards the test torrent, outside any VPN.
watch_leaks() { adb shell "tcpdump -i any -nn -l 'host 198.51.100.7 or port 6881' " > "$OUT/$1.pcap.txt" 2>&1 & echo $!; }

echo "=== A: VPN only, no VPN"
P=$(watch_leaks A)
adb shell monkey -p $APP -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 30
state; shot A
echo "tracker announces: $(grep -c announce "$OUT/host.log")"
kill $P; echo "packets: $(grep -c ' IP ' "$OUT/A.pcap.txt")"; grep ' IP ' "$OUT/A.pcap.txt" | head -5

echo "=== B: VPN connected"
adb shell am start -n test.vpn/.Main --es address 10.111.0.2
for i in 1 2 3 4 5 6; do sleep 5; state; done
shot B
grep -E "announce|seeder" "$OUT/host.log" | tail -4
# Check that the watch used for the leak test does see torrent packets when there are some.
P=$(watch_leaks B); sleep 6; kill $P; echo "control: packets seen with the VPN up: $(grep -c ' IP ' "$OUT/B.pcap.txt")"; grep -m3 ' IP ' "$OUT/B.pcap.txt"
adb shell "ip addr show | grep -A3 tun"

echo "=== C: VPN lost"
adb shell am start -n test.vpn/.Main --ez stop true
sleep 3
P=$(watch_leaks C)
BEFORE=$(grep -c announce "$OUT/host.log")
state
sleep 45
state; shot C
echo "tracker announces after the drop: $(( $(grep -c announce "$OUT/host.log") - BEFORE ))"
kill $P; head -3 "$OUT/C.pcap.txt"; echo "packets after the drop: $(grep -c ' IP ' "$OUT/C.pcap.txt")"; grep ' IP ' "$OUT/C.pcap.txt" | head -10
grep seeder "$OUT/host.log" | tail -2

echo "=== D: VPN back with another address"
adb shell am start -n test.vpn/.Main --es address 10.111.0.9
for i in $(seq 1 40); do sleep 5; S=$(state); echo "$S"; case "$S" in DONE*) break;; esac; done
shot D
adb shell "find /sdcard/Download/Shardly -type f -exec md5sum {} +"; md5sum "$OUT/seed/shardly-test.bin"
grep announce "$OUT/host.log"
adb shell am start -n test.vpn/.Main --ez stop true; sleep 3
adb logcat -d -s FakeVpn:* | tail -20
adb logcat -d | grep -E "FATAL|AndroidRuntime|Fatal signal" | head -20
head -15 "$OUT/host.log"
