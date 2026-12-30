#!/usr/bin/env bash
# Jingyu Cast · GPL-3.0
# Feed simulated macOS output to the local helper without touching a network.
set -eu
cd "$(dirname "$0")/.."
uname() { echo Darwin; }
sysctl() { echo Macmini9,1; }
sw_vers() { echo 15.2; }
pmset() {
    [[ "$*" == "-g custom" ]] || return 1
    printf 'Battery Power:\n womp 0\n sleep 1\nAC Power:\n womp 1\n sleep 30\n'
}
networksetup() {
    [[ "$*" == "-listallhardwareports" ]] || return 1
    echo 'Hardware Port: Wi-Fi
Device: en0
Ethernet Address: 00:11:22:33:44:55
Hardware Port: USB Ethernet
Device: en1
Hardware Port: Private Adapter
Device: en2'
}
ipconfig() {
    [[ $1 == getifaddr && $2 != en2 ]] || return 1
    echo 192.168.1.23
}
snapshot() { (source tools/check-mac-wake.sh); }
[[ $(snapshot) == 'model=Macmini9,1
macOS=15.2
ac_womp=1
ac_sleep_minutes=30
ipv4_ports=ethernet,wifi' ]]
sysctl() { echo MacPro7,1; }
pmset() { printf 'AC Power:\n sleep 0\n'; }
ipconfig() { return 1; }
[[ $(snapshot) == 'model=MacPro7,1
macOS=15.2
ac_womp=unknown
ac_sleep_minutes=0
ipv4_ports=unknown' ]]
uname() { echo Linux; }
if snapshot 2>/dev/null; then exit 1; else [[ $? == 2 ]]; fi
echo 'Mac wake check fixtures passed'
