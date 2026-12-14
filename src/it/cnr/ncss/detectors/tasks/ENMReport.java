package it.cnr.ncss.detectors.tasks;
import java.math.*;import java.util.*;

/** Verified evidence tables and decimal-format aliases, independent of explanatory prose. */
public final class ENMReport {
    private ENMReport(){}
    public static final String LIMIT="Suitability is predicted habitat, not confirmed occupancy. Grid adjacency measures structural connectivity, not demonstrated dispersal. Training AUC alone does not establish independent predictive reliability. Driver scores describe this fitted model, not causal control or statistical equality of environmental effects.";
    @SuppressWarnings("unchecked") public static String render(Map<String,Map<String,Object>> evidence){
        StringBuilder text=new StringBuilder();
        evidence.forEach((id,obs)->{
            if(!Boolean.TRUE.equals(obs.get("ok")))return;Map<String,Object> d=(Map<String,Object>)obs.get("data");String tool=obs.get("tool").toString();
            switch(tool){
                case "PERFORMANCE"->{text.append("**Model performance [").append(id).append("]**\n\n| Metric | Value |\n|---|---|\n");((Map<String,Object>)d.get("metrics")).forEach((k,v)->row(text,k,v));text.append("\n").append(d.get("auc_meaning")).append(" ").append(d.get("reliability_limit")).append("\n\n");}
                case "EXTENT"->{text.append("**Predicted habitat extent [").append(id).append("]**\n\n");text.append("Suitable cells: ").append(number(d.get("suitable_cells"))).append(" of ").append(number(d.get("predicted_cells"))).append(" assessed cells (").append(number(d.get("suitable_percent_of_predicted_cells"))).append("%). Prediction coverage of the environmental footprint: ").append(number(d.get("prediction_coverage_percent_of_environment"))).append("%. Unpredicted environmental cells: ").append(number(d.get("unpredicted_environmental_cells"))).append(".\n\n").append(d.get("extent_limit")).append("\n\n");}
                case "CONNECTIVITY"->{text.append("**Habitat structure [").append(id).append("]**\n\n").append(d.get("structural_description")).append(" under ").append(number(d.get("neighbors"))).append("-neighbor adjacency.\n\n| Metric | Value |\n|---|---|\n");for(String key:List.of("patch_count","largest_patch_cells","largest_patch_percent_of_suitable","largest_three_patches_percent_of_suitable","mean_patch_cells","median_patch_cells","single_cell_patches"))row(text,key.replace('_',' '),d.get(key));text.append("\nLargest patch sizes (cells): ").append(d.get("largest_patch_sizes_cells")).append(". These are predicted suitable patches, not confirmed occupied or demographically functional core areas.\n\n").append(d.get("connectivity_limit")).append("\n\n");}
                case "DRIVERS"->{text.append("**Environmental drivers: ").append(d.get("method")).append(" [").append(id).append("]**\n\n| Variable | Reported score (%) |\n|---|---|\n");for(Map<String,Object> driver:(List<Map<String,Object>>)d.get("ranking"))row(text,cell(driver.get("name")),driver.get("score_percent"));text.append("\n").append(d.get("interpretation")).append(" Reported score sum: ").append(number(d.get("sum_reported_percent"))).append("%; positive-score variables: ").append(number(d.get("positive_score_drivers"))).append("; variables tied at the top: ").append(number(d.get("tied_top_driver_count"))).append(". Missing score fields: ").append(d.get("missing_driver_scores")).append(". Equal printed scores do not demonstrate equal ecological effects or statistical equivalence.\n\n").append(d.get("driver_limit")).append("\n\n");}
                default->{}
            }
        });
        if(text.isEmpty())throw new IllegalStateException("No successful ENM diagnostic is available to report");return text.toString().strip();
    }
    private static void row(StringBuilder s,String key,Object value){s.append("| ").append(cell(key)).append(" | ").append(number(value)).append(" |\n");}
    private static String cell(Object value){return String.valueOf(value).replace("|","\\|").replace('\n',' ').replace('\r',' ');}
    private static String number(Object v){if(v==null)return "unavailable";if(!(v instanceof Number n)||!Double.isFinite(n.doubleValue()))throw new IllegalArgumentException("Invalid diagnostic statistic");return new BigDecimal(v.toString()).setScale(6,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();}
    static Object validationCopy(Object value){if(value instanceof Map<?,?> m){Map<String,Object> out=new LinkedHashMap<>();m.forEach((k,v)->out.put(k.toString(),validationCopy(v)));return out;}if(value instanceof Iterable<?> values){List<Object> out=new ArrayList<>();values.forEach(v->out.add(validationCopy(v)));return out;}if(value instanceof Number n){BigDecimal exact=new BigDecimal(n.toString());List<BigDecimal> variants=new ArrayList<>();for(int p=0;p<=6;p++)variants.add(exact.setScale(p,RoundingMode.DOWN));return Map.of("observed_value",value,"decimal_renderings",variants);}return value;}
}
