package io.github.juanluci.starling;

import android.os.Looper;
import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

/** Run with Android app_process on the test device. No network or app data required. */
public final class ProbeCatalogUpdate {
    private static CatalogUpdate.Release parse(String version) throws Exception {
        String text = "{\"format\":\"starling-catalog-zh-v1\",\"versionCode\":" + version + "}";
        return CatalogUpdate.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper();
        try (FileInputStream stream = new FileInputStream(args[0])) {
            CatalogUpdate.Release first = CatalogUpdate.parse(stream);
            if (first.version != 1 || first.shouldPrompt(1, 0) || first.shouldPrompt(2, 0))
                throw new AssertionError("Wrong v1 comparison");
        }
        CatalogUpdate.Release ten = parse("10");
        if (!ten.shouldPrompt(2, 0) || ten.shouldPrompt(0, 0) || ten.shouldPrompt(2, 10)
                || ten.shouldPrompt(10, 0) || ten.shouldPrompt(11, 0))
            throw new AssertionError("Version comparison or suppression failed");
        if (!ten.downloadUrl().equals("https://pd.qq.com/s/ggff4k4xun?b=9"))
            throw new AssertionError("Wrong download path");
        for (String invalid : new String[] {"0", "-1", "1.3", "null", "2147483648", "\"2\""}) {
            if (parse(invalid) != null) throw new AssertionError(invalid);
        }
        if (CatalogUpdate.parse(new ByteArrayInputStream("{\"versionCode\":35}".getBytes())) != null)
            throw new AssertionError("Launcher metadata must not trigger catalog update");
        try {
            CatalogUpdate.parse(new ByteArrayInputStream(new byte[16385]));
            throw new AssertionError("Oversize metadata accepted");
        } catch (java.io.IOException expected) {}
        System.out.println("Catalog metadata and version checks passed");
    }
}
