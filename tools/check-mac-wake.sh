#!/usr/bin/env bash
# Jingyu Cast · GPL-3.0
# Read-only snapshot for a Mac mini or Mac Pro. Do not print addresses or host names.
set -u
export LC_ALL=C
if [[ $(uname -s) != Darwin ]]; then
    echo 'Run this check locally on the Mac that shares the folder.' >&2
    exit 2
fi

model=$(sysctl -n hw.model 2>/dev/null)
version=$(sw_vers -productVersion 2>/dev/null)
[[ $model =~ ^[A-Za-z]+[0-9]+,[0-9]+$ ]] || model=unknown
[[ $version =~ ^[0-9]+(\.[0-9]+)+$ ]] || version=unknown
printf 'model=%s\nmacOS=%s\n' "$model" "$version"

# Report only the desktop power profile. Never infer support from a missing key.
pmset -g custom 2>/dev/null | awk '
    BEGIN { wake = sleep = "unknown" }
    /:$/ { ac = ($0 ~ /^[[:space:]]*AC Power:$/) }
    ac && $1 == "womp" && $2 ~ /^[01]$/ { wake = $2 }
    ac && $1 == "sleep" && $2 ~ /^[0-9]+$/ { sleep = $2 }
    END { print "ac_womp=" wake; print "ac_sleep_minutes=" sleep }
'

# A configured interface does not establish a route to the TV.
ports=$(networksetup -listallhardwareports 2>/dev/null | awk '
    /^Hardware Port:/ {
        kind = "other"
        if ($0 ~ /Wi-Fi|AirPort/) kind = "wifi"
        else if ($0 ~ /Ethernet/) kind = "ethernet"
    }
    $1 == "Device:" && $2 ~ /^en[0-9]+$/ && kind { print $2, kind }
' | while read -r device kind; do
    if ipconfig getifaddr "$device" >/dev/null 2>&1; then
        printf '%s\n' "$kind"
    fi
done | sort -u | paste -sd, -)
printf 'ipv4_ports=%s\n' "${ports:-unknown}"
