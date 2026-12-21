package com.cinetv.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;

import com.cinetv.launcher.device.MemoryOptimizer;
import com.cinetv.launcher.service.AppLauncher;

/**
 * Routes official YouTube intents, voice assistant queries, and deep links directly to TizenTube Cobalt.
 */
public class YouTubeBridgeActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent incoming = getIntent();
        Uri data = incoming != null ? incoming.getData() : null;
        PackageManager pm = getPackageManager();

        for (String targetPkg : AppLauncher.YOUTUBE_PACKAGES) {
            try {
                if (!pm.getApplicationInfo(targetPkg, 0).enabled) continue;
            } catch (Throwable ignored) {
                continue;
            }
            TvKeyInterceptorService.markYouTubeActive(targetPkg);
            MemoryOptimizer.prepareForPlayback(this, targetPkg);

            if (data != null) {
                try {
                    Intent viewIntent = new Intent(Intent.ACTION_VIEW, data);
                    viewIntent.setPackage(targetPkg);
                    viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    viewIntent.putExtra("url", data.toString());
                    if (viewIntent.resolveActivity(pm) != null) {
                        startActivity(viewIntent);
                        finish();
                        return;
                    }
                } catch (Throwable ignored) {
                }
                try {
                    Intent explicitData = AppLauncher.launchIntent(pm, targetPkg);
                    if (explicitData != null) {
                        explicitData.setAction(Intent.ACTION_VIEW);
                        explicitData.setData(data);
                        explicitData.putExtra("url", data.toString());
                        explicitData.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        startActivity(explicitData);
                        finish();
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }

            try {
                Intent launch = AppLauncher.launchIntent(pm, targetPkg);
                if (launch != null) {
                    if (data != null) launch.putExtra("url", data.toString());
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(launch);
                    finish();
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        finish();
    }
}
