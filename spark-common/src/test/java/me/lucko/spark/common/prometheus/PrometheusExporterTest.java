/*
 * This file is part of spark.
 *
 *  Copyright (c) lucko (Luck) <luck@lucko.me>
 *  Copyright (c) contributors
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package me.lucko.spark.common.prometheus;

import com.google.common.collect.ImmutableMap;
import me.lucko.spark.test.plugin.TestSparkPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PrometheusExporterTest {

    @Test
    public void testOffByDefault(@TempDir Path directory) {
        try (TestSparkPlugin plugin = new TestSparkPlugin(directory)) {
            assertNull(PrometheusExporter.startIfConfigured(plugin.platform(), null));
        }
    }

    @Test
    public void testServesMetrics(@TempDir Path directory) throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }

        try (TestSparkPlugin plugin = new TestSparkPlugin(directory, ImmutableMap.of("prometheusBind", "127.0.0.1:" + port))) {
            PrometheusExporter exporter = PrometheusExporter.startIfConfigured(plugin.platform(),
                    w -> w.gauge("spark_players_online", "Players online.", 7));
            assertNotNull(exporter);

            try {
                HttpURLConnection conn = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/metrics").openConnection();
                assertEquals(200, conn.getResponseCode());
                assertTrue(conn.getContentType().startsWith("text/plain; version=0.0.4"));

                String body = read(conn.getInputStream());
                assertTrue(body.contains("# TYPE spark_cpu_usage gauge\n"), body);
                assertTrue(body.contains("spark_memory_heap_bytes{kind=\"max\"} "), body);
                assertTrue(body.contains("# TYPE spark_gc_collections_total counter\n"), body);
                assertTrue(body.endsWith("spark_players_online 7\n"), body);

                HttpURLConnection post = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/metrics").openConnection();
                post.setRequestMethod("POST");
                assertEquals(405, post.getResponseCode());
            } finally {
                exporter.close();
            }
        }
    }

    @Test
    public void testBadBindDoesNotThrow(@TempDir Path directory) {
        try (TestSparkPlugin plugin = new TestSparkPlugin(directory, ImmutableMap.of("prometheusBind", "no-port"))) {
            assertNull(PrometheusExporter.startIfConfigured(plugin.platform(), null));
        }
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) != -1; ) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
