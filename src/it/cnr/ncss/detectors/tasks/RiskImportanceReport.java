package it.cnr.ncss.detectors.tasks;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Renders only successful computed observations when free-text finalisation is rejected. */
public final class RiskImportanceReport {
    private RiskImportanceReport() { }

    public static String render(Map<String, Object> observations) {
        List<String> sections = new ArrayList<>();
        observations.forEach((id, item) -> {
            Map<?, ?> observation = map(item);
            if (!Boolean.TRUE.equals(observation.get("ok"))) return;
            Map<?, ?> data = map(observation.get("data"));
            String section = switch (String.valueOf(observation.get("tool"))) {
                case "RANK" -> ranking(id, data);
                case "FEATURE" -> feature(id, data);
                case "PROFILE" -> profile(id, data);
                default -> "";
            };
            if (!section.isBlank()) sections.add(section);
        });
        if (sections.isEmpty()) throw new IllegalStateException("No successful analytical observation is available for a verified report");
        return "The completed analysis is reported below from the tool observations. "
                + "The model's explanatory draft was not accepted, so this report contains computed evidence only.\n\n"
                + String.join("\n\n", sections)
                + "\n\nThese patterns characterise existing risk labels. They do not establish which pressures cause risk or which intervention would reduce it. "
                + "High biodiversity, productivity or tree cover can represent fragile ecological assets to preserve; their association with a risk label does not make them harmful pressures. "
                + "Aridity and precipitation-loss fields must be interpreted as their encoded indicators, not raw physical measurements. "
                + "Health, stability and resilience are broader than these labels. No numerical scenario was simulated.";
    }

    private static String ranking(String id, Map<?, ?> data) {
        String method = String.valueOf(data.get("method"));
        StringBuilder text = new StringBuilder("**Observed risk-class ranking [" + cell(id) + "]**\n\n");
        if (method.equals("CONTRAST")) {
            text.append("Method: CONTRAST. Variables are ordered by the absolute high-minus-low mean difference divided by population standard deviation. "
                    + "Scores retain their sign: a positive score means a higher mean in the high-risk class; a negative score means a higher mean in the low-risk class. "
                    + "Scores are unitless class contrasts, not percentages of risk or predictive importance.\n\n");
        } else if (method.equals("LEGACY")) {
            text.append("Method: LEGACY high-risk characterisation. Selected variables are ordered by their original characterisation score. "
                    + "The original threshold is an unsorted positional lookup, not a population median; the ranking depends on row order. "
                    + "Scores are not contribution percentages or predictive importance.\n\n");
        } else throw new IllegalArgumentException("Unknown computed ranking method");
        text.append("Scope: ").append(cell(data.get("scope"))).append(". ").append(cell(data.get("tie_note"))).append("\n\n");
        List<?> ranked = list(data.get("ranking"));
        if (ranked.isEmpty()) text.append("No variable has a defined score under this ranking rule.");
        else {
            text.append("| Rank | Variable | Score | High-risk mean | Low-risk mean |\n|---|---|---|---|---|\n");
            int position = 0;
            for (Object value : ranked) {
                Map<?, ?> row = map(value);
                text.append("| ").append(++position).append(" | ").append(cell(row.get("name"))).append(" | ")
                        .append(number(row.get("score"))).append(" | ").append(number(row.get("high_risk_mean")))
                        .append(" | ").append(number(row.get("low_risk_mean"))).append(" |\n");
            }
        }
        List<?> excluded = list(data.get("not_ranked"));
        if (!excluded.isEmpty()) {
            text.append("\nNot ranked under this rule: ");
            List<String> names = new ArrayList<>();
            for (Object value : excluded) { Map<?, ?> row = map(value); names.add(cell(row.get("name")) + " (" + cell(row.get("reason")) + ")"); }
            text.append(String.join("; ", names)).append(". This does not establish ecological irrelevance or indirect causation.");
        }
        return text.toString();
    }

    private static String feature(String id, Map<?, ?> data) {
        StringBuilder text = new StringBuilder("**" + cell(data.get("name")) + " [" + cell(id) + "]**\n\n");
        text.append(cell(data.get("description"))).append("\n\n");
        text.append("| Statistic | Population | High-risk class | Low-risk class |\n|---|---|---|---|\n");
        Map<?, ?> population = map(data.get("population")), high = map(data.get("high_risk")), low = map(data.get("low_risk"));
        for (String key : List.of("valid_numeric_rows", "missing_or_non_numeric_rows", "mean", "median", "population_sd")) {
            text.append("| ").append(key.replace('_', ' ')).append(" | ").append(number(population.get(key)))
                    .append(" | ").append(number(high.get(key))).append(" | ").append(number(low.get(key))).append(" |\n");
        }
        text.append("\nSigned standardised high-minus-low contrast: ").append(number(data.get("standardised_high_minus_low")))
                .append(". This describes class separation, not a causal or exclusive effect.");
        return text.toString();
    }

    private static String profile(String id, Map<?, ?> data) {
        StringBuilder text = new StringBuilder("**Observed " + cell(data.get("group")) + " class profile [" + cell(id) + "]**\n\n");
        text.append("Class label: ").append(cell(data.get("class_label"))).append("; records: ").append(number(data.get("class_rows")))
                .append("; share of dataset: ").append(number(data.get("percent_of_dataset"))).append("%.\n\n");
        text.append("| Variable | Class mean | Population mean | Class median | Valid class records |\n|---|---|---|---|---|\n");
        for (Object value : list(data.get("variables"))) {
            Map<?, ?> row = map(value), stats = map(row.get("class_statistics")), pop = map(row.get("population_statistics"));
            text.append("| ").append(cell(row.get("name"))).append(" | ").append(number(stats.get("mean")))
                    .append(" | ").append(number(pop.get("mean"))).append(" | ").append(number(stats.get("median")))
                    .append(" | ").append(number(stats.get("valid_numeric_rows"))).append(" |\n");
        }
        text.append("\nThis profile is not an importance ranking or a tested intervention. Undefined numeric statistics are shown explicitly.");
        return text.toString();
    }

    private static Map<?, ?> map(Object value) {
        if (value instanceof Map<?, ?> map) return map;
        throw new IllegalArgumentException("Malformed analytical observation");
    }
    private static List<?> list(Object value) {
        if (value instanceof List<?> list) return list;
        throw new IllegalArgumentException("Malformed analytical observation list");
    }
    private static String number(Object value) {
        if (value == null) return "undefined";
        if (!(value instanceof Number n) || !Double.isFinite(n.doubleValue())) throw new IllegalArgumentException("Invalid computed statistic");
        return new BigDecimal(value.toString()).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
    private static String cell(Object value) { return value == null ? "" : value.toString().replace("|", "\\|").replace('\n', ' ').replace('\r', ' '); }
}
