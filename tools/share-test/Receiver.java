package test.lilyflower.receiver;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;

/** Report exactly which bytes a separate app can read via the share sheet. */
public final class Receiver extends Activity {
    @Override @SuppressWarnings("deprecation")
    public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView view = new TextView(this);
        setContentView(view);
        Intent intent = getIntent();
        ClipData clip = intent.getClipData();
        List<Uri> streams = Intent.ACTION_SEND.equals(intent.getAction())
            ? Collections.singletonList(intent.getParcelableExtra(Intent.EXTRA_STREAM))
            : intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
        try {
            if (clip.getItemCount() != streams.size() ||
                (intent.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
                throw new IllegalArgumentException("Unexpected grants");
            }
            List<String> sums = new ArrayList<>();
            for (int i = 0; i < streams.size(); ++i) {
                Uri uri = streams.get(i);
                if (!"content".equals(uri.getScheme()) || !uri.equals(clip.getItemAt(i).getUri())) {
                    throw new IllegalArgumentException("Unexpected URI");
                }
                CRC32 sum = new CRC32();
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    byte[] bytes = new byte[8192];
                    for (int n; (n = input.read(bytes)) != -1;) sum.update(bytes, 0, n);
                }
                sums.add(Long.toHexString(sum.getValue()));
            }
            Collections.sort(sums);
            view.setText("Received " + intent.getType() + " " + sums);
        } catch (Exception failure) {
            view.setText("Failed: " + failure);
        }
    }
}
