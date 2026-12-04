#!/bin/sh
# For the owner-run Synology pilot stack "my-biz", not a generic firewall tool.
set -eu
PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin:/var/packages/ContainerManager/target/usr/bin
export PATH
umask 077
mode=${1:---check}
case "$mode" in --check|--apply|--remove) ;; *) echo "Use --check, --apply or --remove" >&2; exit 2;; esac
[ "$#" -le 1 ] || exit 2
state=/var/run/mybiz-synology-firewall
chain=FORWARD_FIREWALL
die() { echo "MyBiz: $*" >&2; exit 1; }
ipt() { iptables -w 5 "$@"; }
valid_bridge() { printf '%s\n' "$1" | grep -Eq '^[A-Za-z0-9_.-]{1,15}$'; }
valid_ip() {
    awk -v ip="$1" 'BEGIN {
      if (split(ip,a,/[.]/)!=4) exit 1
      for (i=1;i<=4;i++) if (a[i] !~ /^[0-9]+$/ || a[i]+0>255) exit 1
      if (!(a[1]==10 || (a[1]==172 && a[2]>=16 && a[2]<=31) || (a[1]==192 && a[2]==168))) exit 1
    }'
}

network() {
    name=my-biz_$1
    tuple=$(docker network inspect --format '{{.Id}} {{.Internal}} {{.Driver}} {{index .Labels "com.docker.compose.project"}}' "$name")
    set -- $tuple
    [ "$#" -eq 4 ] && [ "$2" = true ] && [ "$3" = bridge ] && [ "$4" = my-biz ] || die "$name is not the expected internal Compose bridge."
    printf '%s\n' "$1" | grep -Eq '^[0-9a-f]{64}$' || die 'Invalid network ID.'
    id=$1
    bridge=$(docker network inspect --format '{{index .Options "com.docker.network.bridge.name"}}' "$name")
    case "$bridge" in ''|'<no value>') bridge=docker-$(printf '%.8s' "$id");; esac
    valid_bridge "$bridge" && [ -d "/sys/class/net/$bridge/bridge" ] || die "Local bridge not found for $name."
    printf '%s %s\n' "$id" "$bridge"
}

endpoint() {
    service=$1
    net=my-biz_$2
    expected_id=$3
    tuple=$(docker inspect --type container --format \
        '{{index .Config.Labels "com.docker.compose.project"}} {{index .Config.Labels "com.docker.compose.service"}} {{with index .NetworkSettings.Networks "'"$net"'"}}{{.NetworkID}} {{.IPAddress}}{{end}}' \
        "my-biz-$service-1")
    set -- $tuple
    [ "$#" -eq 4 ] && [ "$1" = my-biz ] && [ "$2" = "$service" ] && [ "$3" = "$expected_id" ] \
        && valid_ip "$4" || die "$service does not have the expected active address in $net. Retry once it is attached."
    printf '%s\n' "$4"
}

# Add/remove only an exact, marked rule; never delete rules by position.
rule() {
    operation=$1; shift
    set -- -i "$1" -o "$1" -s "$2/32" -d "$3/32" -p tcp "$4" "$5" \
        -m conntrack --ctstate "$6" -m comment --comment mybiz-pilot-managed -j RETURN
    if ipt -C "$chain" "$@" >/dev/null 2>&1; then
        if [ "$operation" = remove ]; then ipt -D "$chain" "$@"; fi
    elif [ "$operation" = add ]; then
        ipt -I "$chain" 1 "$@"
    fi
}

pair() {
    [ "$#" -eq 5 ] || die 'Invalid endpoint state.'
    valid_bridge "$2" && valid_ip "$3" && valid_ip "$4" && [ "$3" != "$4" ] || die 'Invalid endpoint state.'
    case "$5" in 5432|8080) ;; *) die 'Unexpected application port.';; esac
    rule "$1" "$2" "$3" "$4" --dport "$5" NEW,ESTABLISHED
    rule "$1" "$2" "$4" "$3" --sport "$5" ESTABLISHED
}

if [ "$mode" != --remove ]; then
    private=$(network private)
    web=$(network web)
    private_id=${private% *}; private_bridge=${private#* }
    web_id=${web% *}; web_bridge=${web#* }
    private_back=$(endpoint backend private "$private_id")
    private_db=$(endpoint db private "$private_id")
    web_front=$(endpoint frontend web "$web_id")
    web_back=$(endpoint backend web "$web_id")
    priv_now="$private_bridge $private_back $private_db 5432"
    web_now="$web_bridge $web_front $web_back 8080"
    echo "backend → db: $priv_now"
    echo "frontend → backend: $web_now"
    if [ "$mode" = --check ]; then exit 0; fi
fi

[ "$(id -u)" -eq 0 ] || die 'Use sudo for --apply or --remove.'
ipt -S "$chain" >/dev/null || die "DSM $chain chain not found. No other chain will be modified."
[ ! -L "$state" ] || die 'Unsafe state path.'
mkdir -p "$state"
chmod 700 "$state"
mkdir "$state/lock" 2>/dev/null || die 'Another invocation is active.'
trap 'rmdir "$state/lock"' EXIT

if [ "$mode" = --apply ]; then
    # Discover both flows before changing any rules. Add current rules first
    # so refreshing a healthy stack causes no unnecessary interruption.
    pair add $priv_now
    pair add $web_now
fi
for slot in private web; do
    current=
    if [ "$mode" = --apply ]; then
        case "$slot" in private) current=$priv_now;; web) current=$web_now;; esac
    fi
    if [ -f "$state/$slot" ]; then
        old=$(cat "$state/$slot")
        if [ "$old" != "$current" ]; then pair remove $old; fi
    fi
    if [ -n "$current" ]; then
        printf '%s\n' "$current" >"$state/$slot.new"
        mv -f "$state/$slot.new" "$state/$slot"
    else
        rm -f "$state/$slot"
    fi
done
echo "MyBiz: $mode complete; other firewall rules unchanged."
