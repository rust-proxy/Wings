set -eu
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
umask 077
action=$1 owner=$2 source=$3 digest=$4
case "$owner" in ''|*[!0-9]*|0) echo "A desktop user ID is required" >&2; exit 1;; esac
case "$action" in install|uninstall) ;; *) exit 2;; esac

if [ "$(uname -s)" = Darwin ]; then
    state='/Library/Application Support/WingsTun'
    unit=/Library/LaunchDaemons/rs.wings.tun.plist
else
    state=/var/lib/wings-tun
    unit=/etc/systemd/system/wings-tun.service
fi
# Both parents are system-owned. Reject a pre-existing redirected installation.
[ ! -L "$state" ] && [ ! -L "$unit" ] || exit 2
install -d -o root -m 0700 "$state"
if [ "$action" = install ]; then
    staged=$(mktemp "$state/core.XXXXXX")
    trap 'rm -f "$staged"' EXIT
    install -o root -m 0700 "$source" "$staged"
    if [ "$(uname -s)" = Darwin ]; then
        actual=$(shasum -a 256 "$staged")
    else
        actual=$(sha256sum "$staged")
    fi
    [ "${actual%% *}" = "$digest" ] || { echo "Application core changed during authorization" >&2; exit 1; }
fi

if [ "$(uname -s)" = Darwin ]; then
    if launchctl print system/rs.wings.tun >/dev/null 2>&1; then
        launchctl bootout system/rs.wings.tun
    fi
elif [ -f "$unit" ]; then
    systemctl disable --now wings-tun.service
fi

if [ "$action" = uninstall ]; then
    rm -f "$unit"
    rm -rf "$state"
    rm -f /var/run/wings-tun/control.sock /var/run/wings-tun/service.lock
    rmdir /var/run/wings-tun 2>/dev/null || :
    if [ "$(uname -s)" != Darwin ]; then systemctl daemon-reload; fi
    exit 0
fi

mv -f "$staged" "$state/wings-desktop-core"
printf '%s\n' "$owner" > "$state/owner"
if [ "$(uname -s)" = Darwin ]; then
    cat > "$unit" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>rs.wings.tun</string>
<key>ProgramArguments</key><array><string>/Library/Application Support/WingsTun/wings-desktop-core</string><string>--service</string></array>
<key>WorkingDirectory</key><string>/Library/Application Support/WingsTun</string>
<key>RunAtLoad</key><true/><key>KeepAlive</key><true/>
</dict></plist>
PLIST
    chmod 0644 "$unit"
    launchctl bootstrap system "$unit"
else
    cat > "$unit" <<'UNIT'
[Unit]
Description=Wings desktop TUN service
After=network.target
[Service]
ExecStart=/var/lib/wings-tun/wings-desktop-core --service
ExecStopPost=/var/lib/wings-tun/wings-desktop-core --recover-routes
WorkingDirectory=/var/lib/wings-tun
RuntimeDirectory=wings-tun
RuntimeDirectoryMode=0755
UMask=0077
Restart=on-failure
NoNewPrivileges=yes
CapabilityBoundingSet=CAP_NET_ADMIN CAP_NET_RAW CAP_CHOWN
ProtectSystem=strict
ProtectHome=yes
ReadWritePaths=/var/lib/wings-tun
[Install]
WantedBy=multi-user.target
UNIT
    chmod 0644 "$unit"
    systemctl daemon-reload
    systemctl enable --now wings-tun.service
fi
