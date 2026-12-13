package it.cnr.ncss.detectors.tasks;

import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Request-local CSV snapshot and generic descriptive tools. No model decisions live here. */
public final class DataTable {
    private final String file;
    private final String sha256;
    private final String retrievedAt;
    private final List<String> names;
    private final List<List<String>> rows;
    private final Map<Integer, Map<String, Object>> statistics = new HashMap<>();
    private static final Set<String> MISSING = Set.of("", "na", "n/a", "null", "nan", "inf", "-inf", "+inf",
            "infinity", "-infinity", "+infinity");

    public static DataTable fromCsv(byte[] bytes, String file, Instant retrievedAt) throws Exception {
        return new DataTable(bytes, file, retrievedAt);
    }

    private DataTable(byte[] bytes, String file, Instant retrievedAt) throws Exception {
        this.file = file;
        this.retrievedAt = retrievedAt.toString();
        this.sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        List<List<String>> records = parseCsv(text);
        if (records.isEmpty()) throw new IllegalArgumentException("The live CSV has no header");
        names = records.getFirst().stream().map(String::strip).toList();
        if (names.stream().anyMatch(String::isEmpty) || new HashSet<>(names).size() != names.size()) {
            throw new IllegalArgumentException("The live CSV has blank or duplicate column names");
        }
        List<List<String>> body = new ArrayList<>();
        for (int i = 1; i < records.size(); i++) {
            List<String> row = records.get(i);
            if (row.size() != names.size()) {
                throw new IllegalArgumentException("CSV record " + (i + 1) + " has " + row.size()
                        + " fields; expected " + names.size());
            }
            body.add(List.copyOf(row));
        }
        rows = List.copyOf(body);
    }

    public int columnCount() { return names.size(); }
    public int rowCount() { return rows.size(); }
    public String file() { return file; }
    public String sha256() { return sha256; }

    private Map<String, Object> source() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", file);
        result.put("sha256", sha256);
        result.put("retrieved_at", retrievedAt);
        result.put("rows_in_live_csv", rows.size());
        result.put("note", "Retrieval time is not the dataset reference year. Rows are CSV records, not necessarily spatial cells. "
                + "Statistics use all records. Blank/NA/null/non-finite tokens are counted as missing. "
                + "CSV has a header only; subsequent records are data, not assumed description rows.");
        return result;
    }

    public Map<String, Object> catalog() {
        Map<String, Object> result = source();
        List<Map<String, Object>> columns = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) columns.add(Map.of("index", i, "name", names.get(i)));
        result.put("columns", columns);
        return result;
    }

    public Map<String, Object> column(int index) {
        if (index < 0 || index >= names.size()) throw new IllegalArgumentException("Unknown column index " + index);
        return statistics.computeIfAbsent(index, this::calculateColumn);
    }

    public Map<String, Object> overview() {
        Map<String, Object> result = source();
        List<Map<String, Object>> columns = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) columns.add(column(i));
        result.put("columns", columns);
        result.put("interpretation_note", "Numeric means describe recorded values. Numeric category codes are not physical measurements. "
                + "Do not infer units, causal effects or scenario predictions. Category shares use all non-missing values as denominator.");
        return result;
    }

    private Map<String, Object> calculateColumn(int index) {
        int missing = 0, numeric = 0, nonNumeric = 0;
        BigDecimal sum = BigDecimal.ZERO;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        Map<String, Integer> counts = new HashMap<>();
        for (List<String> row : rows) {
            String value = row.get(index).strip();
            if (MISSING.contains(value.toLowerCase(Locale.ROOT))) { missing++; continue; }
            try {
                double d = Double.parseDouble(value);
                if (!Double.isFinite(d)) { missing++; continue; }
                numeric++;
                sum = sum.add(BigDecimal.valueOf(d));
                min = Math.min(min, d); max = Math.max(max, d);
            } catch (NumberFormatException ex) { nonNumeric++; }
            counts.merge(value, 1, Integer::sum);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("index", index); result.put("name", names.get(index));
        result.put("rows", rows.size()); result.put("missing", missing);
        result.put("numeric_count", numeric); result.put("non_numeric_count", nonNumeric);
        result.put("mean", numeric == 0 ? null : sum.divide(BigDecimal.valueOf(numeric), MathContext.DECIMAL128).doubleValue());
        result.put("min", numeric == 0 ? null : min); result.put("max", numeric == 0 ? null : max);
        result.put("distinct_non_missing", counts.size());
        List<Map<String, Object>> top = new ArrayList<>();
        int nonMissing = rows.size() - missing;
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey())).limit(5).forEach(entry ->
                    top.add(Map.of("value", entry.getKey(), "count", entry.getValue(),
                            "percent_of_non_missing", 100.0 * entry.getValue() / nonMissing)));
        result.put("top_values", top);
        result.put("top_values_omitted", Math.max(0, counts.size() - top.size()));
        return java.util.Collections.unmodifiableMap(result);
    }

    // RFC-style quoted fields, escaped quotes, CRLF and embedded newlines. Invalid
    // row widths or unterminated quotes are errors, never silently dropped records.
    static List<List<String>> parseCsv(String text) {
        List<List<String>> records = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false, closed = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { field.append('"'); i++; }
                    else { quoted = false; closed = true; }
                } else field.append(c);
            } else if (c == ',' || c == '\n' || c == '\r') {
                boolean emptyLine = row.isEmpty() && field.isEmpty() && !closed;
                row.add(field.toString()); field.setLength(0); closed = false;
                if (c != ',') {
                    if (!emptyLine) records.add(List.copyOf(row));
                    row.clear();
                    if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                }
            } else if (c == '"' && field.isEmpty() && !closed) { quoted = true; }
            else {
                if (closed || c == '"') throw new IllegalArgumentException("Malformed quoted CSV field");
                field.append(c);
            }
        }
        if (quoted) throw new IllegalArgumentException("Unterminated quoted CSV field");
        if (!row.isEmpty() || !field.isEmpty() || closed) {
            row.add(field.toString()); records.add(List.copyOf(row));
        }
        return records;
    }
}
