package test.vpn;

import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.*;

/**
 * A stand-in VPN for tests: forwards only UDP, out of the emulator's normal network.
 * 198.51.100.7 (a public-looking test address) is delivered to the build computer.
 */
public class FakeVpn extends VpnService {
    static final String FAKE = "198.51.100.7", HOST = "10.0.2.2";
    private volatile ParcelFileDescriptor tun;
    private final Map<String, DatagramSocket> nat = new HashMap<>();
    private final Map<String, Integer> seen = new TreeMap<>();

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && i.getBooleanExtra("stop", false)) { stop(); stopSelf(); return START_NOT_STICKY; }
        String address = i == null ? null : i.getStringExtra("address");
        if (address != null && tun == null) start(address);
        return START_NOT_STICKY;
    }

    private void start(String address) {
        try {
            Builder b = new Builder().addAddress(address, 32).addRoute("0.0.0.0", 0).addDnsServer("8.8.8.8")
                    .setMtu(1400).setBlocking(true).setSession("fake");
            b.addDisallowedApplication(getPackageName());
            tun = b.establish();
            Log.i("FakeVpn", "up " + address + " " + (tun != null));
            final ParcelFileDescriptor fd = tun;
            new Thread(() -> pump(fd)).start();
        } catch (Exception e) { Log.e("FakeVpn", "start", e); }
    }

    private synchronized void stop() {
        ParcelFileDescriptor fd = tun;
        tun = null;
        for (DatagramSocket s : nat.values()) s.close();
        nat.clear();
        try { if (fd != null) fd.close(); } catch (IOException ignored) { }
        Log.i("FakeVpn", "down; udp sent " + seen);
        seen.clear();
    }

    private void pump(ParcelFileDescriptor fd) {
        try {
            FileInputStream in = new FileInputStream(fd.getFileDescriptor());
            FileOutputStream out = new FileOutputStream(fd.getFileDescriptor());
            byte[] p = new byte[32767];
            while (tun == fd) {
                int n = in.read(p);
                if (n < 28 || (p[0] >> 4) != 4 || p[9] != 17) continue;
                int h = (p[0] & 15) * 4;
                byte[] src = Arrays.copyOfRange(p, 12, 16), dst = Arrays.copyOfRange(p, 16, 20);
                int sport = u16(p, h), dport = u16(p, h + 2), len = u16(p, h + 4) - 8;
                String to = InetAddress.getByAddress(dst).getHostAddress();
                String real = to.equals(FAKE) ? HOST : to;
                String key = sport + ">" + to + ":" + dport;
                DatagramSocket s;
                synchronized (this) {
                    seen.merge(to + ":" + dport, 1, Integer::sum);
                    s = nat.get(key);
                    if (s == null) {
                        s = new DatagramSocket();
                        protect(s);
                        nat.put(key, s);
                        final DatagramSocket socket = s;
                        new Thread(() -> back(socket, out, dst, dport, src, sport)).start();
                    }
                }
                try { s.send(new DatagramPacket(p, h + 8, len, InetAddress.getByName(real), dport)); }
                catch (IOException e) { Log.w("FakeVpn", "send " + to, e); }
            }
        } catch (Exception e) { Log.i("FakeVpn", "pump ended " + e); }
    }

    private void back(DatagramSocket s, FileOutputStream out, byte[] from, int fromPort, byte[] to, int toPort) {
        byte[] data = new byte[20000];
        try {
            while (!s.isClosed()) {
                DatagramPacket d = new DatagramPacket(data, data.length);
                s.receive(d);
                int n = d.getLength(), total = 28 + n;
                ByteBuffer b = ByteBuffer.allocate(total);
                b.put((byte) 0x45).put((byte) 0).putShort((short) total).putShort((short) 0).putShort((short) 0x4000)
                 .put((byte) 64).put((byte) 17).putShort((short) 0).put(from).put(to)
                 .putShort((short) fromPort).putShort((short) toPort).putShort((short) (8 + n)).putShort((short) 0)
                 .put(data, 0, n);
                byte[] pkt = b.array();
                int sum = 0;
                for (int i = 0; i < 20; i += 2) sum += u16(pkt, i);
                while ((sum >> 16) != 0) sum = (sum & 0xffff) + (sum >> 16);
                pkt[10] = (byte) (~sum >> 8); pkt[11] = (byte) ~sum;
                synchronized (out) { out.write(pkt); }
            }
        } catch (IOException ignored) { }
    }

    private static int u16(byte[] p, int i) { return ((p[i] & 255) << 8) | (p[i + 1] & 255); }

    @Override public void onDestroy() { stop(); super.onDestroy(); }
}
