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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class MetricWriterTest {

    @Test
    public void testHeaderOncePerMetric() {
        String text = new MetricWriter()
                .gauge("spark_tps", "Ticks per second.", 20, "window", "1m")
                .gauge("spark_tps", "Ticks per second.", 19.5, "window", "5m")
                .counter("spark_gc_collections_total", "Collections.", 3)
                .toString();

        assertEquals(
                "# HELP spark_tps Ticks per second.\n" +
                "# TYPE spark_tps gauge\n" +
                "spark_tps{window=\"1m\"} 20\n" +
                "spark_tps{window=\"5m\"} 19.5\n" +
                "# HELP spark_gc_collections_total Collections.\n" +
                "# TYPE spark_gc_collections_total counter\n" +
                "spark_gc_collections_total 3\n",
                text
        );
    }

    @Test
    public void testLabelEscaping() {
        String text = new MetricWriter()
                .gauge("m", "h", 1, "world", "a\"b\\c\nd", "dim", "-1")
                .toString();

        assertEquals("# HELP m h\n# TYPE m gauge\nm{world=\"a\\\"b\\\\c\\nd\",dim=\"-1\"} 1\n", text);
    }

    @Test
    public void testSpecialValues() {
        assertEquals("NaN", MetricWriter.format(Double.NaN));
        assertEquals("+Inf", MetricWriter.format(Double.POSITIVE_INFINITY));
        assertEquals("-Inf", MetricWriter.format(Double.NEGATIVE_INFINITY));
        assertEquals("-1", MetricWriter.format(-1));
        assertEquals("0.25", MetricWriter.format(0.25));
        assertEquals("1.0E20", MetricWriter.format(1e20));
    }

    @Test
    public void testOddLabels() {
        assertThrows(IllegalArgumentException.class, () -> new MetricWriter().gauge("m", "h", 1, "world"));
    }
}
