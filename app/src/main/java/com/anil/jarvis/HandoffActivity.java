package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 📤 (15 Dec) The see-through step between a Jarvis note and another video editor: opens the editor he chose (or asks
 * which, when he named none) with the files, then 🤖 C when his switch is on. Shows nothing else.
 */
public class HandoffActivity extends Activity {

    static Intent intent(Context c, String pkg, List<Uri> uris, List<String> mimes) {
        return new Intent(c, HandoffActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("pkg", pkg == null ? "" : pkg)
                .putParcelableArrayListExtra("uris", new ArrayList<>(uris))
                .putStringArrayListExtra("mimes", new ArrayList<>(mimes));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        ArrayList<Uri> uris = in.getParcelableArrayListExtra("uris");
        ArrayList<String> mimes = in.getStringArrayListExtra("mimes");
        if (uris == null || uris.isEmpty() || mimes == null || mimes.size() != uris.size()) { finish(); return; }
        String pkg = in.getStringExtra("pkg");
        List<OtherEditors.Editor> eds = OtherEditors.list(this);
        if (pkg != null && !pkg.isEmpty()) for (OtherEditors.Editor e : eds) if (e.pkg.equals(pkg)) { go(e, uris, mimes); return; }
        if (eds.isEmpty()) {
            Toast.makeText(this, "ఫోన్‌లో వీడియో ఎడిటర్ యాప్ ఏదీ కనిపించలేదు (CapCut, VN, InShot…). Play Store నుంచి మీరే వేసుకోవచ్చు.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        String[] names = new String[eds.size()];
        for (int i = 0; i < names.length; i++) names[i] = eds.get(i).label + (eds.get(i).activity.isEmpty() ? " (యాప్ మాత్రమే తెరుస్తుంది)" : "");
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("📤 ఏ ఎడిటర్‌లో తెరవాలి? (" + uris.size() + " ఫైళ్లు)")
                .setItems(names, (d, i) -> go(eds.get(i), uris, mimes))
                .setOnCancelListener(d -> finish())
                .setNegativeButton("వద్దు", (d, i) -> finish())
                .show();
    }

    private void go(OtherEditors.Editor e, List<Uri> uris, List<String> mimes) {
        String r = OtherEditors.open(this, e, uris, mimes);
        Toast.makeText(this, r, Toast.LENGTH_LONG).show();
        finish();
    }
}
