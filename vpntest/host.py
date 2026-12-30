"""The test's own torrent: random bytes, a UDP tracker and a seeder, all on the build computer."""
import libtorrent as lt, os, socket, struct, sys, threading, time, json

out = sys.argv[1]
os.makedirs(out + "/seed", exist_ok=True)
with open(out + "/seed/shardly-test.bin", "wb") as f:
    f.write(os.urandom(24 * 1024 * 1024))
fs = lt.file_storage()
lt.add_files(fs, out + "/seed/shardly-test.bin")
ct = lt.create_torrent(fs)
ct.add_tracker("udp://198.51.100.7:6969/announce")
lt.set_piece_hashes(ct, out + "/seed")
data = lt.bencode(ct.generate())
open(out + "/test.torrent", "wb").write(data)

def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)

def tracker():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.bind(("0.0.0.0", 6969))
    while True:
        p, addr = s.recvfrom(2048)
        if len(p) < 16:
            continue
        action, tx = struct.unpack(">II", p[8:16])
        if action == 0:
            s.sendto(struct.pack(">IIQ", 0, tx, 12345), addr)
        elif action == 1:
            port = struct.unpack(">H", p[96:98])[0]
            log("announce from", addr, "port", port, "event", struct.unpack(">I", p[80:84])[0])
            reply = struct.pack(">IIIII", 1, tx, 5, 1, 1)
            if port != 6999:
                # The seeder, as the phone sees it through the pretend VPN.
                reply += socket.inet_aton("198.51.100.7") + struct.pack(">H", 6999)
            s.sendto(reply, addr)

threading.Thread(target=tracker, daemon=True).start()
ses = lt.session({"listen_interfaces": "0.0.0.0:6999", "enable_dht": False, "enable_lsd": False,
                  "enable_upnp": False, "enable_natpmp": False, "upload_rate_limit": 250 * 1024,
                  "allow_multiple_connections_per_ip": True})
# Rate limits normally skip nearby peers; apply them to everyone.
f = lt.ip_filter()
f.add_rule("0.0.0.0", "255.255.255.255", 1 << 0)
try:
    ses.set_peer_class_filter(f)
except Exception as e:
    log("no rate limit:", e)
h = ses.add_torrent({"ti": lt.torrent_info(out + "/test.torrent"), "save_path": out + "/seed"})
while True:
    st = h.status()
    log("seeder", st.state, "peers", st.num_peers, "uploaded", st.total_payload_upload)
    time.sleep(5)
