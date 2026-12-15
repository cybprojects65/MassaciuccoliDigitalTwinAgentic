package it.cnr.ncss.detectors.tasks;

import java.util.List;
import java.util.Map;

/** Deterministic reporting of successful DATA observations; no new calculations or interpretations. */
public final class DataReport {
    private DataReport() { }

    public static String render(Map<String,Object> evidence) {
        StringBuilder report = new StringBuilder();
        boolean rendered = false;
        for (var entry : evidence.entrySet()) {
            if (!(entry.getValue() instanceof Map<?,?> observation)
                    || !Boolean.TRUE.equals(observation.get("ok"))
                    || !(observation.get("data") instanceof Map<?,?> data)) continue;
            String citation = " [" + entry.getKey() + "]";
            switch (String.valueOf(observation.get("tool"))) {
                case "CATALOG" -> {
                    report.append("Available columns in the live dataset").append(citation).append(":\n\n");
                    for (Object value : list(data.get("columns"))) {
                        if (value instanceof Map<?,?> column) report.append("- ").append(label(column.get("name"))).append('\n');
                    }
                    report.append("\nThis catalog lists column names; it does not report their measured values.\n\n");
                    rendered = true;
                }
                case "OVERVIEW" -> {
                    report.append("Computed column summaries").append(citation).append(":\n\n");
                    for (Object value : list(data.get("columns"))) if (value instanceof Map<?,?> column) column(report, column, citation);
                    if (data.get("interpretation_note") instanceof String note) report.append(note).append("\n\n");
                    rendered = true;
                }
                case "COLUMN" -> { column(report, data, citation); rendered = true; }
                default -> { }
            }
        }
        if (!rendered) throw new IllegalStateException("No successful DATA observation is available for a verified report");
        return report.append("Only inspected columns and computed statistics are reported; any other requested quantities have not been computed.").toString();
    }

    private static void column(StringBuilder report, Map<?,?> data, String citation) {
        report.append(label(data.get("name"))).append(citation).append(":\n\n");
        field(report, data, "rows", "CSV records");
        field(report, data, "missing", "Missing values");
        field(report, data, "numeric_count", "Numeric values");
        field(report, data, "non_numeric_count", "Non-numeric values");
        field(report, data, "mean", "Mean of recorded numeric values");
        field(report, data, "min", "Minimum recorded numeric value");
        field(report, data, "max", "Maximum recorded numeric value");
        field(report, data, "distinct_non_missing", "Distinct non-missing values");
        for (Object item : list(data.get("top_values"))) if (item instanceof Map<?,?> value) {
            report.append("- Recorded value: ").append(label(value.get("value")))
                    .append("; count: ").append(value.get("count"))
                    .append("; percentage of non-missing values: ").append(value.get("percent_of_non_missing")).append("%\n");
        }
        field(report, data, "top_values_omitted", "Additional distinct values omitted from the top-value list");
        report.append("\nNumeric codes are not necessarily physical measurements; category shares are not necessarily basin-area shares.\n\n");
    }
    private static void field(StringBuilder report, Map<?,?> data, String key, String name) {
        if (data.containsKey(key)) report.append("- ").append(name).append(": ")
                .append(data.get(key) == null ? "undefined" : data.get(key)).append('\n');
    }
    private static List<?> list(Object value) { return value instanceof List<?> list ? list : List.of(); }
    private static String label(Object value) {
        return String.valueOf(value).replace("\r", " ").replace("\n", " ");
    }
}
