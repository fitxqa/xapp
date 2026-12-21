#!/bin/bash
# Xapp relay (TURN) server setup — run once on a fresh Ubuntu 22.04/24.04 server:
#   curl -fsSL https://raw.githubusercontent.com/fitxqa/xapp/main/scripts/relay_setup.sh | sudo bash
# It installs coturn, makes a random password, opens the ports and prints the line to put in GitHub.
set -e
[ "$(id -u)" = 0 ] || { echo "Run with sudo"; exit 1; }
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq && apt-get install -y -qq coturn curl >/dev/null
IP=$(curl -fsS4 https://api.ipify.org || hostname -I | awk '{print $1}')
PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
cat > /etc/turnserver.conf <<CONF
# Xapp relay
listening-port=3478
alt-listening-port=443
external-ip=$IP
min-port=49152
max-port=65535
realm=xapp
lt-cred-mech
user=xapp:$PASS
fingerprint
no-cli
no-multicast-peers
no-tlsv1
no-tlsv1_1
stale-nonce=600
total-quota=200
user-quota=40
# never relay into private / local networks (keeps the server safe)
denied-peer-ip=0.0.0.0-0.255.255.255
denied-peer-ip=10.0.0.0-10.255.255.255
denied-peer-ip=100.64.0.0-100.127.255.255
denied-peer-ip=127.0.0.0-127.255.255.255
denied-peer-ip=169.254.0.0-169.254.255.255
denied-peer-ip=172.16.0.0-172.31.255.255
denied-peer-ip=192.168.0.0-192.168.255.255
log-file=/var/log/turnserver.log
simple-log
CONF
sed -i 's/^#\?TURNSERVER_ENABLED=.*/TURNSERVER_ENABLED=1/' /etc/default/coturn 2>/dev/null || true
# allow port 443 for a non-root service
setcap 'cap_net_bind_service=+ep' "$(command -v turnserver)" 2>/dev/null || true
mkdir -p /etc/systemd/system/coturn.service.d
printf '[Service]\nAmbientCapabilities=CAP_NET_BIND_SERVICE\n' > /etc/systemd/system/coturn.service.d/xapp.conf
if command -v ufw >/dev/null; then ufw allow 22/tcp >/dev/null; ufw allow 3478 >/dev/null; ufw allow 443 >/dev/null; ufw allow 49152:65535/udp >/dev/null; fi
systemctl daemon-reload; systemctl enable coturn >/dev/null 2>&1; systemctl restart coturn
sleep 2; systemctl is-active --quiet coturn && echo "Relay is running." || { echo "Relay failed to start:"; journalctl -u coturn -n 20 --no-pager; exit 1; }
echo
echo "========================================================================"
echo " Put this in GitHub: fitxqa/xapp → Settings → Secrets and variables →"
echo " Actions → New repository secret.  Name: XAPP_RU_TURN   Value:"
echo
echo "   $IP|xapp|$PASS"
echo
echo " (Don't paste it in chat. Tell Claude \"done\" when the secret is saved.)"
echo " Also open these ports in your hosting firewall if it has one:"
echo "   UDP+TCP 3478, UDP+TCP 443, UDP 49152-65535"
echo "========================================================================"
