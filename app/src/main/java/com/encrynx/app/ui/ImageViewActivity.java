package com.encrynx.app.ui;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.ImageView;
import android.widget.Toast;

import com.encrynx.app.EncrynxApp;

/** Shows one received or sent photo full screen. The photo is decrypted in memory only. */
public class ImageViewActivity extends Activity {

    public static final String EXTRA_MESSAGE_ID = "message_id";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        setTitle("Photo");
        ImageView view = new ImageView(this);
        view.setBackgroundColor(Color.BLACK);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        setContentView(view);

        String id = getIntent().getStringExtra(EXTRA_MESSAGE_ID);
        Bitmap bmp = null;
        try {
            byte[] jpeg = id == null ? null : EncrynxApp.get().media().load(id);
            if (jpeg != null) {
                bmp = MediaHelper.decodeSampled(jpeg, 2048);
            }
        } catch (Exception ignored) {
        }
        if (bmp == null) {
            Toast.makeText(this, "This photo could not be opened on this phone.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        view.setImageBitmap(bmp);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
