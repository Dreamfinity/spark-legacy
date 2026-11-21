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

import java.util.HashSet;
import java.util.Set;

/**
 * Writes metrics in the Prometheus text exposition format (version 0.0.4).
 *
 * <p>All samples of one metric must be written one after another: the format does not allow a metric's samples to be
 * interleaved with another metric's.</p>
 */
public final class MetricWriter {
    private final StringBuilder out = new StringBuilder();
    private final Set<String> declared = new HashSet<>();

    /**
     * Writes a gauge sample.
     *
     * @param name the metric name
     * @param help the help text, written once per metric
     * @param value the value
     * @param labels label names and values, alternating
     * @return this writer
     */
    public MetricWriter gauge(String name, String help, double value, String... labels) {
        return sample(name, "gauge", help, value, labels);
    }

    /**
     * Writes a counter sample. The name should end in {@code _total}.
     *
     * @param name the metric name
     * @param help the help text, written once per metric
     * @param value the value
     * @param labels label names and values, alternating
     * @return this writer
     */
    public MetricWriter counter(String name, String help, double value, String... labels) {
        return sample(name, "counter", help, value, labels);
    }

    private MetricWriter sample(String name, String type, String help, double value, String[] labels) {
        if (labels.length % 2 != 0) {
            throw new IllegalArgumentException("labels must be name/value pairs: " + name);
        }
        if (this.declared.add(name)) {
            this.out.append("# HELP ").append(name).append(' ').append(help).append('\n');
            this.out.append("# TYPE ").append(name).append(' ').append(type).append('\n');
        }

        this.out.append(name);
        if (labels.length != 0) {
            this.out.append('{');
            for (int i = 0; i < labels.length; i += 2) {
                if (i != 0) {
                    this.out.append(',');
                }
                this.out.append(labels[i]).append("=\"");
                escape(labels[i + 1]);
                this.out.append('"');
            }
            this.out.append('}');
        }
        this.out.append(' ').append(format(value)).append('\n');
        return this;
    }

    private void escape(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\':
                    this.out.append("\\\\");
                    break;
                case '"':
                    this.out.append("\\\"");
                    break;
                case '\n':
                    this.out.append("\\n");
                    break;
                default:
                    this.out.append(c);
            }
        }
    }

    static String format(double value) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "+Inf" : "-Inf";
        }
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return Long.toString((long) value);
        }
        return Double.toString(value);
    }

    @Override
    public String toString() {
        return this.out.toString();
    }
}
