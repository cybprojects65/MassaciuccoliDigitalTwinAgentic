package it.cnr.ncss.detectors.tasks;

import java.math.*;
import java.util.*;

/** Deterministic reporting of verified comparisons and precision-aware narrative validation copies. */
public final class RiskComparisonReport {
    private RiskComparisonReport() { }
    public static final String LIMIT="These comparisons describe existing risk-label patterns or conditional random-forest sensitivity estimates, not causal effects or validated intervention benefits. "
        +"Health, stability and resilience are broader than the available risk labels. A lower predicted high-risk share does not imply that losing biodiversity, trees or grassland is ecologically beneficial. "
        +"Climate indicator scenarios are proxies, not calibrated physical rainfall or PET forecasts. Spatial/temporal extrapolation and intervention effects have not been independently validated.";

    @SuppressWarnings("unchecked") public static String render(Map<String,Object> result,String reference) {
        Map<String,Object> a=(Map<String,Object>)result.get("A"),b=(Map<String,Object>)result.get("B");
        StringBuilder text=new StringBuilder("**Verified comparison ["+reference+"]**\n\n");
        text.append("A: ").append(cell(a.get("original_alternative"))).append("\n\nB: ").append(cell(b.get("original_alternative"))).append("\n\n");
        if(result.get("mode").equals("PAIRED_SCENARIOS")) {
            String winner=result.get("higher_predicted_high_risk_share").toString();
            text.append(winner.equals("TIE")?"The alternatives tie in predicted high-risk cell share. This does not imply identical distributions across all risk classes.":"Alternative "+winner+" has the higher predicted high-risk cell share under the specified assumptions.").append("\n\n");
            text.append("| Metric | A | B |\n|---|---|---|\n");
            row(text,"Reference high-risk share (%)",a,b,"reference_high_risk_share_percent");
            row(text,"Scenario high-risk share (%)",a,b,"scenario_high_risk_share_percent");
            row(text,"Change from reference (percentage points)",a,b,"high_risk_share_change_percentage_points");
            row(text,"Relative high-risk count change (%)",a,b,"relative_high_risk_count_change_percent");
            text.append("\nA minus B: ").append(number(result.get("A_minus_B_high_risk_cells"))).append(" high-risk cells; ")
                .append(number(result.get("A_minus_B_high_risk_share_percentage_points"))).append(" percentage points. Undefined relative changes indicate a zero high-risk reference count.\n\n");
            text.append("Reference class counts: ").append(cell(a.get("reference_predicted_class_counts"))).append(". A class counts: ").append(cell(a.get("scenario_predicted_class_counts"))).append(". B class counts: ").append(cell(b.get("scenario_predicted_class_counts"))).append(".\n\n");
            for(String side:List.of("A","B")) {
                Map<String,Object> data=side.equals("A")?a:b;
                Map<String,Object> check=(Map<String,Object>)data.get("scenario_check");
                text.append("**Applied changes in ").append(side).append("**\n\n");
                for(Map<String,Object> t:(List<Map<String,Object>>)check.get("transformations")) {
                    boolean percent=t.get("mode").equals("BY_PERCENT"),assumed=t.get("magnitude_source").equals("assumed_default");
                    text.append(assumed?"Assumed (amount unspecified): ":"Specified: ").append(cell(t.get("feature"))).append(" ")
                        .append(((Number)t.get("value")).doubleValue()>0?"+":"").append(number(t.get("value"))).append(percent?"% relative change":" input units")
                        .append("; input means ").append(number(t.get("reference_mean"))).append(" → ").append(number(t.get("scenario_mean"))).append(". ")
                        .append(cell(t.get("semantics"))).append(" Changed cells: ").append(number(t.get("cells_changed"))).append(". Physically clipped cells: ").append(number(t.get("physically_clipped_cells"))).append(".\n\n");
                }
                text.append("Out-of-training-range scenario cells: ").append(number(((Map<?,?>)check.get("scenario_outside_support")).get("distinct_cells"))).append(". Values are retained; random forests do not reliably extrapolate. Other predictors, including historical loss indicators, are held fixed.\n\n");
            }
            Map<?,?> model=(Map<?,?>)result.get("model");
            text.append("Both alternatives use the same fitted model and the complete observed-input baseline. Held-out label-reproduction accuracy: ")
                .append(number(model.get("held_out_accuracy"))).append("; macro F1: ").append(number(model.get("held_out_macro_f1"))).append(". The final model is refit on all dataset records; the random hold-out test is not spatial or intervention validation.");
        } else {
            text.append("Method: observed signed high-minus-low class-mean difference divided by population standard deviation (CONTRAST). These are unitless class-separation scores, not percentages of risk or predictive importance.\n\n");
            text.append("| Alternative | Variable | Signed contrast | High-risk mean | Low-risk mean |\n|---|---|---|---|---|\n");
            for(String side:List.of("A","B"))for(Map<String,Object> f:(List<Map<String,Object>>)(side.equals("A")?a:b).get("features")) {
                text.append("| ").append(side).append(" | ").append(cell(f.get("name"))).append(" | ").append(number(f.get("standardised_high_minus_low")))
                    .append(" | ").append(number(((Map<?,?>)f.get("high_risk")).get("mean"))).append(" | ").append(number(((Map<?,?>)f.get("low_risk")).get("mean"))).append(" |\n");
            }
            text.append("\nPositive contrasts mean higher values in the high-risk class; negative contrasts mean higher values in the low-risk class. Features are ordered by absolute contrast within each alternative; no group contribution score was computed. "
                +"Climate stress is represented by temperature, aridity and precipitation-loss indicators; hydrological stress by aridity and precipitation-loss indicators when those groups are requested. "
                +"No numerical intervention or scenario was simulated here. These observations cannot establish which strategy is more effective, which variable contributes more causally, or which pressure changes resilience more. Conservation means preserving ecological assets, not an assumed increase in species richness.");
        }
        return text.toString();
    }
    private static void row(StringBuilder text,String label,Map<String,Object>a,Map<String,Object>b,String key){text.append("| ").append(label).append(" | ").append(number(a.get(key))).append(" | ").append(number(b.get(key))).append(" |\n");}
    private static String number(Object value){if(value==null)return "undefined";if(!(value instanceof Number n)||!Double.isFinite(n.doubleValue()))throw new IllegalArgumentException("Invalid computed comparison number");return new BigDecimal(value.toString()).setScale(6,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();}
    private static String cell(Object value){return String.valueOf(value).replace("|","\\|").replace('\n',' ').replace('\r',' ');}
    static Object validationCopy(Object value) {
        if(value instanceof Map<?,?> map){Map<String,Object> copy=new LinkedHashMap<>();map.forEach((key,item)->copy.put(key.toString(),validationCopy(item)));return copy;}
        if(value instanceof Iterable<?> values){List<Object> copy=new ArrayList<>();values.forEach(item->copy.add(validationCopy(item)));return copy;}
        if(value instanceof Number n){BigDecimal exact=new BigDecimal(n.toString());List<BigDecimal> formatted=new ArrayList<>();for(int places=0;places<=6;places++)formatted.add(exact.setScale(places,RoundingMode.DOWN));return Map.of("observed_value",value,"truncated_decimal_renderings",formatted);}
        return value;
    }
}
