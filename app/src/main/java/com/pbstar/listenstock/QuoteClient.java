package com.pbstar.listenstock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.Charset;
import javax.net.ssl.HttpsURLConnection;

final class QuoteClient {
    static String read(String symbols) throws IOException {
        if (!symbols.matches("(?:sh|sz)[0-9]{6}(?:,(?:sh|sz)[0-9]{6}){0,79}")) {
            throw new IOException("Invalid symbol list");
        }
        HttpsURLConnection connection = (HttpsURLConnection)
                new URL("https://qt.gtimg.cn/?q=" + symbols).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Quote service error");
            try (InputStream stream = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    if (output.size() + count > 512000) throw new IOException("Response too large");
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), Charset.forName("GBK"));
            }
        } finally {
            connection.disconnect();
        }
    }
}
