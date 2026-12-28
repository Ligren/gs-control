#!/bin/bash
# One-time root step: the bridge becomes a system service with its own restricted
# user (instead of running under your own login), so it can be started and
# stopped like any other service, for example from a dashboard.
#
#   sudo bash ~/projects/gs-bridge/system-setup.sh
#
# It expects the bridge's files and its .venv in ~/projects/gs-bridge of the
# account that runs sudo.
#
# Same address as before (port 8765 on the home network). If the new service does
# not answer, the old one is switched back on and nothing else is left changed.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "Run with sudo."; exit 1; }
OWNER="${SUDO_USER:?Run it with sudo from your own account}"
OWNER_UID=$(id -u "$OWNER")
SRC=/home/$OWNER/projects/gs-bridge
OLD_DATA=/home/$OWNER/.local/share/gs-bridge
USER_UNIT=/home/$OWNER/.config/systemd/user/gs-bridge.service
MON=/home/$OWNER/projects/server-monitor
as_owner() { setpriv --reuid="$OWNER" --regid="$OWNER" --init-groups env XDG_RUNTIME_DIR="/run/user/$OWNER_UID" HOME="/home/$OWNER" "$@"; }

for f in gs_bridge.py index.html faults.json .venv/bin/python; do
  [ -e "$SRC/$f" ] || { echo "Missing $SRC/$f"; exit 1; }
done

# ---- account, folders ----
id gsbridge >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin gsbridge
usermod -a -G bluetooth gsbridge
install -d -o root -g root -m 755 /opt/gs-bridge
install -d -o gsbridge -g gsbridge -m 700 /var/lib/gs-bridge

# ---- deploy script: copies the project folder to /opt (root-owned) and restarts ----
cat > /usr/local/sbin/gs-bridge-deploy <<DEPLOY
#!/bin/bash
# Copies the bridge's code and Python packages from the project folder to /opt/gs-bridge
# (root-owned, read-only to the service) and restarts it.
set -euo pipefail
SRC=$SRC
python3 -I -m py_compile "\$SRC/gs_bridge.py"
python3 -I -c 'import json,sys; json.load(open(sys.argv[1]))' "\$SRC/faults.json"
rm -rf "\$SRC/__pycache__"
install -o root -g root -m 644 "\$SRC/gs_bridge.py" "\$SRC/index.html" "\$SRC/faults.json" /opt/gs-bridge/
rsync -r --links --delete --chmod=D755,F644 --exclude __pycache__ "\$SRC/.venv/" /opt/gs-bridge/.venv/
chown -R root:root /opt/gs-bridge
/opt/gs-bridge/.venv/bin/python -I -c 'import aiohttp, bleak'
systemctl restart gs-bridge
echo "deployed"
DEPLOY
chmod 755 /usr/local/sbin/gs-bridge-deploy

# ---- the service ----
cat > /etc/systemd/system/gs-bridge.service <<'UNIT'
[Unit]
Description=GS Control bridge (UGREEN PowerRoam over Bluetooth)
After=bluetooth.target network-online.target
Wants=network-online.target

[Service]
User=gsbridge
Group=gsbridge
SupplementaryGroups=bluetooth
WorkingDirectory=/opt/gs-bridge
Environment=PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 GS_DATA=/var/lib/gs-bridge HOME=/var/lib/gs-bridge
ExecStart=/opt/gs-bridge/.venv/bin/python /opt/gs-bridge/gs_bridge.py
Restart=always
RestartSec=5
NoNewPrivileges=yes
ProtectSystem=strict
ReadWritePaths=/var/lib/gs-bridge
ProtectHome=yes
PrivateTmp=yes
ProtectKernelTunables=yes
ProtectKernelModules=yes
ProtectKernelLogs=yes
ProtectControlGroups=yes
ProtectClock=yes
ProtectHostname=yes
RestrictNamespaces=yes
RestrictRealtime=yes
RestrictSUIDSGID=yes
LockPersonality=yes
SystemCallArchitectures=native
CapabilityBoundingSet=
AmbientCapabilities=
RestrictAddressFamilies=AF_INET AF_INET6 AF_UNIX AF_NETLINK
UMask=0077
MemoryMax=300M

[Install]
WantedBy=multi-user.target
UNIT

cat > /etc/sudoers.d/gs-bridge <<SUDO
$OWNER ALL=(root) NOPASSWD: /usr/local/sbin/gs-bridge-deploy ""
$OWNER ALL=(root) NOPASSWD: /usr/bin/systemctl start gs-bridge, /usr/bin/systemctl stop gs-bridge, /usr/bin/systemctl restart gs-bridge
SUDO
chmod 440 /etc/sudoers.d/gs-bridge
visudo -cf /etc/sudoers.d/gs-bridge >/dev/null

# ---- what the bridge remembered (the station's address, its history) moves with it ----
if [ -d "$OLD_DATA" ] && [ -z "$(ls -A /var/lib/gs-bridge)" ]; then
  cp -a "$OLD_DATA/." /var/lib/gs-bridge/
  chown -R gsbridge:gsbridge /var/lib/gs-bridge
fi

# ---- switch over: the old one off (it holds the port), the new one on ----
echo "Switching from the login service to the system service..."
as_owner systemctl --user disable --now gs-bridge 2>/dev/null || true
systemctl daemon-reload
systemctl enable gs-bridge >/dev/null 2>&1
back() {
  echo "FAILED: $1"
  systemctl disable --now gs-bridge >/dev/null 2>&1 || true
  as_owner systemctl --user enable --now gs-bridge || true
  echo "The old service was switched back on."
  journalctl -u gs-bridge -n 15 --no-pager -o cat || true
  exit 1
}
/usr/local/sbin/gs-bridge-deploy >/dev/null || back "the deploy step did not finish"
ok=""
for i in $(seq 1 20); do
  sleep 1
  if python3 -I -c 'import urllib.request,json,sys; json.load(urllib.request.urlopen("http://127.0.0.1:8765/api/state", timeout=3))' 2>/dev/null; then ok=1; break; fi
done
[ -n "$ok" ] || back "the new service does not answer on port 8765"
[ "$(systemctl is-active gs-bridge)" = active ] || back "the new service is not running"
if journalctl -u gs-bridge --since "-1 min" --no-pager -o cat | grep -q -i -E "AccessDenied|not authorized|org.freedesktop.DBus.Error.AccessDenied"; then
  back "the new service is not allowed to use Bluetooth"
fi
rm -f "$USER_UNIT"
as_owner systemctl --user daemon-reload || true
echo "  the bridge answers on port 8765 as a system service."

# ---- optional: a server-monitor dashboard next to it learns the bridge can be paused ----
if [ -f "$MON/control-setup.sh" ] && [ -f "$MON/apps.json" ]; then
as_owner python3 -I - "$MON/apps.json" <<'PY'
import json, sys
p = sys.argv[1]
apps = json.load(open(p))
for a in apps:
    if a["unit"] == "gs-bridge.service":
        a["scope"] = "system"
        a["control"] = True
json.dump(apps, open(p, "w"), indent=2)
open(p, "a").write("\n")
PY
bash "$MON/control-setup.sh"
fi
