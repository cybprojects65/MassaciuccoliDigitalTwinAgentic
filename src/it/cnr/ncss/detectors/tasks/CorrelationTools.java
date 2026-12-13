package it.cnr.ncss.detectors.tasks;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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

import it.cnr.ncss.detectors.models.CorrelationModel;
import it.cnr.ncss.utils.UtilsDTO;

/** Immutable request snapshot; reuse the reactive model's statistical formulas. */
public final class CorrelationTools {
    private record Feature(int index, String name, String description, boolean categorical,
                           List<String> values, int missing, int distinct) { }
    private static final Set<String> MISSING = Set.of("", "na", "n/a", "null", "nan", "inf", "-inf", "+inf", "infinity", "-infinity", "+infinity");
    private final String file;
    private final String hash;
    private final int rows;
    private final List<Feature> features;
    private final List<String> excluded;
    private final Map<String, Map<String, Object>> pairs = new HashMap<>();

    public static CorrelationTools fromCsv(byte[] bytes, String file, String longitude, String latitude, String risk) throws Exception {
        return new CorrelationTools(bytes, file, longitude, latitude, risk);
    }
    private CorrelationTools(byte[] bytes, String file, String longitude, String latitude, String risk) throws Exception {
        this.file = file;
        hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        List<List<String>> records = DataTable.parseCsv(text);
        if (records.size() < 2) throw new IllegalArgumentException("Expected the configured KB header and description row");
        List<String> names = records.get(0).stream().map(String::strip).toList();
        if (new HashSet<>(names).size() != names.size() || names.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Blank or duplicate dataset column names");
        }
        for (int i = 1; i < records.size(); i++) if (records.get(i).size() != names.size()) {
            throw new IllegalArgumentException("Malformed KB record " + (i + 1));
        }
        rows = records.size() - 2; // The configured KB uses exactly one description row.
        List<Feature> selected = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (int column = 0; column < names.size(); column++) {
            String name = names.get(column);
            if (name.equalsIgnoreCase(longitude) || name.equalsIgnoreCase(latitude) || name.equalsIgnoreCase(risk)) {
                skipped.add(name); continue;
            }
            List<String> values = new ArrayList<>();
            List<String> present = new ArrayList<>();
            for (int row = 2; row < records.size(); row++) {
                String value = records.get(row).get(column).strip();
                values.add(value);
                if (!missing(value)) present.add(value);
            }
            boolean categorical = UtilsDTO.isCategorical(present.toArray(String[]::new));
            selected.add(new Feature(selected.size(), name, records.get(1).get(column), categorical,
                    List.copyOf(values), values.size() - present.size(), new HashSet<>(present).size()));
        }
        features = List.copyOf(selected); excluded = List.copyOf(skipped);
        if (features.size() < 2) throw new IllegalArgumentException("At least two eligible environmental variables are required");
    }
    public int featureCount() { return features.size(); }
    public int rowCount() { return rows; }
    public String hash() { return hash; }
    public String file() { return file; }
    private static boolean missing(String value) {
        if (MISSING.contains(value.toLowerCase(Locale.ROOT))) return true;
        try { return !Double.isFinite(Double.parseDouble(value)); }
        catch (NumberFormatException ex) { return false; }
    }
    private Feature feature(int index) {
        if (index < 0 || index >= features.size()) throw new IllegalArgumentException("Unknown environmental column index " + index);
        return features.get(index);
    }
    private Map<String, Object> metadata() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", file); result.put("sha256", hash); result.put("dataset_rows", rows);
        result.put("description_rows_skipped", 1); result.put("excluded_columns", excluded);
        result.put("interpretation_limits", "Descriptive bivariate observational associations. No direct causation, exclusive control, "
                + "intervention effects or causal importance can be established. No significance test, confounder adjustment "
                + "or spatial-autocorrelation correction is performed. Numeric encodings follow the configured processed KB; "
                + "numeric codes are treated as numeric by the existing model, not automatically decoded into physical units.");
        return result;
    }
    public Map<String, Object> catalog() {
        Map<String, Object> result = metadata();
        result.put("columns", features.stream().map(f -> Map.<String,Object>of("index", f.index, "name", f.name,
                "description", f.description, "type", f.categorical ? "categorical" : "numeric", "missing", f.missing)).toList());
        return result;
    }
    public Map<String, Object> describe(int index) {
        Feature f = feature(index);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("index", index); result.put("name", f.name); result.put("description", f.description);
        result.put("type", f.categorical ? "categorical" : "numeric"); result.put("dataset_rows", rows);
        result.put("missing", f.missing); result.put("distinct_non_missing", f.distinct);
        result.put("example_recorded_values", f.values.stream().filter(v -> !missing(v)).distinct().limit(5).toList());
        return result;
    }
    public Map<String, Object> pair(int source, int target) throws Exception {
        Feature a = feature(source), b = feature(target);
        if (source == target) throw new IllegalArgumentException("Choose different source and target variables");
        String key = source + ":" + target;
        if (pairs.containsKey(key)) return pairs.get(key);
        List<String> x = new ArrayList<>(), y = new ArrayList<>();
        for (int row = 0; row < rows; row++) if (!missing(a.values.get(row)) && !missing(b.values.get(row))) {
            x.add(a.values.get(row)); y.add(b.values.get(row));
        }
        String method = a.categorical && b.categorical ? "Cramer's V"
                : a.categorical || b.categorical ? "Correlation ratio eta" : "Pearson r";
        double coefficient = Double.NaN;
        if (x.size() >= 2 && varies(x, a.categorical) && varies(y, b.categorical)) {
            String[] sx = x.toArray(String[]::new), sy = y.toArray(String[]::new);
            if (a.categorical && b.categorical) coefficient = UtilsDTO.cramerV(sx, sy);
            else if (a.categorical) coefficient = UtilsDTO.correlationRatio(sx, numeric(y));
            else if (b.categorical) coefficient = UtilsDTO.correlationRatio(sy, numeric(x));
            else coefficient = UtilsDTO.pearsonCorrelation(numeric(x), numeric(y));
        }
        boolean defined = Double.isFinite(coefficient);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source_index", source); result.put("source_name", a.name);
        result.put("target_index", target); result.put("target_name", b.name);
        result.put("method", method); result.put("defined", defined);
        result.put("coefficient", defined ? coefficient : null);
        result.put("absolute_coefficient", defined ? Math.abs(coefficient) : null);
        result.put("paired_rows", x.size()); result.put("excluded_missing_pairs", rows - x.size());
        result.put("missing_policy", "Pairwise complete cases; NA, blank and non-finite values excluded. No imputation.");
        result.put("direction", !defined ? "undefined" : a.categorical || b.categorical ? "unsigned association"
                : coefficient > 0 ? "positive" : coefficient < 0 ? "negative" : "zero");
        result.put("interpretation", !defined ? "undefined: insufficient pairs or constant variable"
                : a.categorical && b.categorical ? CorrelationModel.cramerInterpretation(coefficient)
                : a.categorical || b.categorical ? CorrelationModel.correlationRatioInterpretation(coefficient)
                : CorrelationModel.pearsonInterpretation(coefficient));
        result.put("strength", defined ? CorrelationModel.cramerInterpretation(Math.abs(coefficient)) : "undefined");
        result.put("causality_established", false);
        Map<String, Object> immutable = java.util.Collections.unmodifiableMap(result);
        pairs.put(key, immutable);
        return immutable;
    }
    private static boolean varies(List<String> values, boolean categorical) {
        if (categorical) return new HashSet<>(values).size() > 1;
        double first = Double.parseDouble(values.getFirst());
        return values.stream().anyMatch(v -> Double.parseDouble(v) != first);
    }
    private static double[] numeric(List<String> values) { return values.stream().mapToDouble(Double::parseDouble).toArray(); }
    public Map<String, Object> rank(int target) throws Exception {
        Feature selected = feature(target);
        Map<String, List<Map<String,Object>>> groups = new LinkedHashMap<>();
        List<Map<String,Object>> undefined = new ArrayList<>();
        for (Feature f : features) if (f.index != target) {
            Map<String,Object> result = pair(f.index, target);
            if (Boolean.TRUE.equals(result.get("defined"))) groups.computeIfAbsent(result.get("method").toString(), k -> new ArrayList<>()).add(result);
            else undefined.add(result);
        }
        List<Map<String,Object>> rankings = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            entry.getValue().sort(Comparator.<Map<String,Object>>comparingDouble(v -> ((Number) v.get("absolute_coefficient")).doubleValue())
                    .reversed().thenComparingInt(v -> ((Number) v.get("source_index")).intValue()));
            rankings.add(Map.of("method", entry.getKey(), "associations", entry.getValue()));
        }
        Map<String,Object> result = metadata();
        result.put("target_index", target); result.put("target_name", selected.name);
        result.put("ranking_rule", "Descending absolute coefficient WITHIN each method; signs preserved. "
                + "Different measures are not directly pooled into one importance ranking. Strongest available association may still be weak.");
        result.put("rankings", rankings); result.put("undefined_associations", undefined);
        return result;
    }
}
