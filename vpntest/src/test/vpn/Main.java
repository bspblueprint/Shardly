package test.vpn;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Bundle;

public class Main extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (VpnService.prepare(this) == null) startService(new Intent(this, FakeVpn.class).putExtras(getIntent()));
        else android.util.Log.e("FakeVpn", "not allowed");
        finish();
    }
}
