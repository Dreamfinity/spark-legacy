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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import me.lucko.spark.api.statistic.misc.DoubleAverageInfo;
import me.lucko.spark.common.SparkPlatform;
import me.lucko.spark.common.monitor.cpu.CpuMonitor;
import me.lucko.spark.common.monitor.memory.GarbageCollectorStatistics;
import me.lucko.spark.common.monitor.tick.TickStatistics;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;

/**
 * Serves spark's statistics at {@code /metrics} for Prometheus-compatible scrapers.
 *
 * <p>Off unless {@code prometheusBind} (host:port) is set in config.json. Everything is read from the HTTP thread:
 * spark's rolling averages, JMX, and whatever the platform's {@link Collector} reads, which must therefore be safe to
 * read off the main thread.</p>
 */
public final class PrometheusExporter implements AutoCloseable {

    /** Platform-specific metrics, written after spark's own. */
    public interface Collector {
        void collect(MetricWriter writer);
    }

    private static final String CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

    private final SparkPlatform platform;
    private final Collector collector;
    private final HttpServer server;
    private final ExecutorService executor;

    private PrometheusExporter(SparkPlatform platform, Collector collector, InetSocketAddress address) throws IOException {
        this.platform = platform;
        this.collector = collector;
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "spark-prometheus");
            thread.setDaemon(true);
            return thread;
        });
        this.server = HttpServer.create(address, 0);
        this.server.createContext("/metrics", this::handle);
        this.server.setExecutor(this.executor);
        this.server.start();
    }

    /**
     * Starts the exporter if {@code prometheusBind} is configured.
     *
     * @param platform the platform
     * @param collector the platform's own metrics
     * @return the running exporter, or null if it is not configured or failed to start
     */
    public static PrometheusExporter startIfConfigured(SparkPlatform platform, Collector collector) {
        String bind = platform.getConfiguration().getString("prometheusBind", "").trim();
        if (bind.isEmpty()) {
            return null;
        }

        int colon = bind.lastIndexOf(':');
        try {
            String host = bind.substring(0, colon);
            int port = Integer.parseInt(bind.substring(colon + 1));
            PrometheusExporter exporter = new PrometheusExporter(platform, collector, new InetSocketAddress(host, port));
            platform.getPlugin().log(Level.INFO, "Prometheus metrics at http://" + bind + "/metrics");
            return exporter;
        } catch (Exception e) {
            // A bad bind or a taken port must not stop spark, nor the server.
            platform.getPlugin().log(Level.WARNING, "Could not start the Prometheus exporter on '" + bind + "'", e);
            return null;
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }

            byte[] body;
            try {
                body = render().getBytes(StandardCharsets.UTF_8);
            } catch (Exception e) {
                this.platform.getPlugin().log(Level.WARNING, "Failed to collect Prometheus metrics", e);
                exchange.sendResponseHeaders(500, -1);
                return;
            }

            exchange.getResponseHeaders().set("Content-Type", CONTENT_TYPE);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        } finally {
            exchange.close();
        }
    }

    String render() {
        MetricWriter w = new MetricWriter();

        // The windowed TPS/MSPT below only change when a tick ends, so a hung server thread freezes them at
        // their last values; this counter stops instead, which is what a stall alert needs.
        if (this.platform.getTickHook() != null) {
            w.counter("spark_ticks_total", "Server ticks since spark started.", this.platform.getTickHook().getCurrentTick());
        }

        TickStatistics ticks = this.platform.getTickStatistics();
        if (ticks != null) {
            String tps = "Ticks per second, averaged over the window (20 is full speed).";
            w.gauge("spark_tps", tps, ticks.tps5Sec(), "window", "5s");
            w.gauge("spark_tps", tps, ticks.tps10Sec(), "window", "10s");
            w.gauge("spark_tps", tps, ticks.tps1Min(), "window", "1m");
            w.gauge("spark_tps", tps, ticks.tps5Min(), "window", "5m");
            w.gauge("spark_tps", tps, ticks.tps15Min(), "window", "15m");

            if (ticks.isDurationSupported()) {
                mspt(w, "10s", ticks.duration10Sec());
                mspt(w, "1m", ticks.duration1Min());
                mspt(w, "5m", ticks.duration5Min());
            }
        }

        String cpu = "CPU usage as a fraction of all cores (0..1), averaged over the window.";
        w.gauge("spark_cpu_usage", cpu, CpuMonitor.processLoad10SecAvg(), "scope", "process", "window", "10s");
        w.gauge("spark_cpu_usage", cpu, CpuMonitor.processLoad1MinAvg(), "scope", "process", "window", "1m");
        w.gauge("spark_cpu_usage", cpu, CpuMonitor.processLoad15MinAvg(), "scope", "process", "window", "15m");
        w.gauge("spark_cpu_usage", cpu, CpuMonitor.systemLoad10SecAvg(), "scope", "system", "window", "10s");
        w.gauge("spark_cpu_usage", cpu, CpuMonitor.systemLoad1MinAvg(), "scope", "system", "window", "1m");
        w.gauge("spark_cpu_usage", cpu, CpuMonitor.systemLoad15MinAvg(), "scope", "system", "window", "15m");

        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        w.gauge("spark_memory_heap_bytes", "JVM heap.", heap.getUsed(), "kind", "used");
        w.gauge("spark_memory_heap_bytes", "JVM heap.", heap.getCommitted(), "kind", "committed");
        w.gauge("spark_memory_heap_bytes", "JVM heap.", heap.getMax(), "kind", "max");
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                w.gauge("spark_memory_pool_used_bytes", "Used bytes per heap pool.", pool.getUsage().getUsed(), "pool", pool.getName());
            }
        }

        Map<String, GarbageCollectorStatistics> gc = GarbageCollectorStatistics.pollStats();
        for (Map.Entry<String, GarbageCollectorStatistics> e : gc.entrySet()) {
            w.counter("spark_gc_collections_total", "Garbage collections since the JVM started.", e.getValue().getCollectionCount(), "gc", e.getKey());
        }
        for (Map.Entry<String, GarbageCollectorStatistics> e : gc.entrySet()) {
            w.counter("spark_gc_time_seconds_total", "Time spent in garbage collection since the JVM started.", e.getValue().getCollectionTime() / 1000.0, "gc", e.getKey());
        }

        if (this.collector != null) {
            this.collector.collect(w);
        }
        return w.toString();
    }

    private static void mspt(MetricWriter w, String window, DoubleAverageInfo info) {
        String help = "Milliseconds per tick over the window (50 or less keeps 20 TPS).";
        w.gauge("spark_mspt", help, info.mean(), "window", window, "stat", "mean");
        w.gauge("spark_mspt", help, info.median(), "window", window, "stat", "median");
        w.gauge("spark_mspt", help, info.percentile95th(), "window", window, "stat", "p95");
        w.gauge("spark_mspt", help, info.max(), "window", window, "stat", "max");
    }

    @Override
    public void close() {
        this.server.stop(0);
        this.executor.shutdownNow();
    }
}
