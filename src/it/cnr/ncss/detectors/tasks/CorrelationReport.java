package it.cnr.ncss.detectors.tasks;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reports the computed PAIR/RANK results without generating ecological interpretations. */
public final class CorrelationReport {
    private CorrelationReport() { }

    public static String render(Map<String,Object> evidence) {
        StringBuilder report = new StringBuilder();
        Set<Object> targets = new LinkedHashSet<>();
        boolean analyzed = false;
        for (var entry : evidence.entrySet()) {
            if (!(entry.getValue() instanceof Map<?,?> observation)
                    || !Boolean.TRUE.equals(observation.get("ok"))
                    || !(observation.get("data") instanceof Map<?,?> data)) continue;
            String citation = " [" + entry.getKey() + "]";
            if ("RANK".equals(observation.get("tool"))) {
                analyzed = true; targets.add(data.get("target_index"));
                report.append("Ranked associations with ").append(cell(data.get("target_name"))).append(citation).append("\n\n");
                report.append("Order follows the absolute coefficient within each method. Signs are retained; different methods are reported separately.\n\n");
                for (Object value : list(data.get("rankings"))) if (value instanceof Map<?,?> group) {
                    report.append(cell(group.get("method"))).append(citation).append("\n\n")
                            .append("| Variable | Coefficient | Direction | Strength | Paired records |\n")
                            .append("|---|---:|---|---|---:|\n");
                    for (Object item : list(group.get("associations"))) if (item instanceof Map<?,?> pair) {
                        report.append("| ").append(cell(pair.get("source_name"))).append(" | ")
                                .append(coefficient(pair)).append(" | ").append(cell(pair.get("direction")))
                                .append(" | ").append(cell(pair.get("strength"))).append(" | ")
                                .append(cell(pair.get("paired_rows"))).append(" |\n");
                    }
                    report.append('\n');
                }
                for (Object value : list(data.get("undefined_associations"))) if (value instanceof Map<?,?> pair)
                    report.append("Undefined association: ").append(cell(pair.get("source_name")))
                            .append("; ").append(cell(pair.get("method"))).append("; ")
                            .append(cell(pair.get("interpretation"))).append(citation).append(".\n\n");
            } else if ("PAIR".equals(observation.get("tool"))) {
                analyzed = true; targets.add(data.get("source_index")); targets.add(data.get("target_index"));
                report.append(cell(data.get("source_name"))).append(" and ").append(cell(data.get("target_name")))
                        .append(citation).append(": ").append(cell(data.get("method")))
                        .append(" = ").append(coefficient(data)).append("; direction: ").append(cell(data.get("direction")))
                        .append("; strength: ").append(cell(data.get("strength")))
                        .append("; paired records: ").append(cell(data.get("paired_rows"))).append(".\n\n");
                if (data.get("missing_policy") instanceof String policy) report.append(policy).append(citation).append("\n\n");
            }
        }
        if (!analyzed) throw new IllegalStateException("No successful correlation analysis available for a verified report");
        for (var entry : evidence.entrySet()) {
            if (!(entry.getValue() instanceof Map<?,?> observation) || !Boolean.TRUE.equals(observation.get("ok"))
                    || !"CATALOG".equals(observation.get("tool")) || !(observation.get("data") instanceof Map<?,?> data)) continue;
            for (Object value : list(data.get("columns"))) if (value instanceof Map<?,?> column && targets.contains(column.get("index")))
                report.append(cell(column.get("name"))).append(": ").append(cell(column.get("description")))
                        .append(" [").append(entry.getKey()).append("]\n\n");
        }
        return report.append("These results use the stored variable encodings. Aridity and precipitation indicators require their recorded definitions; signs do not establish physical causal effects or benefits of drying. A weak association remains weak even when it ranks first. Undefined coefficients are not zero. No significance tests or scenario predictions were computed.").toString();
    }
    private static String coefficient(Map<?,?> pair) {
        if (!Boolean.TRUE.equals(pair.get("defined")) || !(pair.get("coefficient") instanceof Number value)) return "undefined";
        BigDecimal exact = new BigDecimal(value.toString());
        BigDecimal rounded = exact.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
        // Do not turn a tiny nonzero coefficient into a displayed zero.
        return (rounded.signum() == 0 && exact.signum() != 0 ? exact : rounded).toPlainString();
    }
    private static List<?> list(Object value) { return value instanceof List<?> list ? list : List.of(); }
    private static String cell(Object value) {
        return (value == null ? "undefined" : String.valueOf(value)).replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }
}
