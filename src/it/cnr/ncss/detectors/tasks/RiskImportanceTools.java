package it.cnr.ncss.detectors.tasks;

import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import it.cnr.ncss.utils.UtilsDTO;

/** Observed-risk class profiles and explicitly labelled descriptive ranking tools. */
public final class RiskImportanceTools {
    private record Feature(int index, String name, String description, boolean numeric, boolean climate, List<String> values) { }
    private static final Set<String> MISSING = Set.of("", "na", "n/a", "null", "nan", "inf", "-inf", "+inf", "infinity", "-infinity", "+infinity");
    private final String file, hash, riskName, riskDescription, highLabel, lowLabel;
    private final List<Feature> features;
    private final List<String> labels;
    private final Map<String,Integer> counts = new LinkedHashMap<>();
    private final Map<Integer,Map<String,Object>> cache = new HashMap<>();

    public static RiskImportanceTools fromCsv(byte[] bytes, String file, String longitude, String latitude,
                                              String risk, String high, String low) throws Exception {
        return new RiskImportanceTools(bytes,file,longitude,latitude,risk,high,low);
    }
    private RiskImportanceTools(byte[] bytes, String file, String longitude, String latitude, String risk, String high, String low) throws Exception {
        this.file=file; highLabel=high; lowLabel=low;
        if(high==null || low==null || high.equals(low)) throw new IllegalArgumentException("Distinct high/low risk labels are required");
        hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String text=new String(bytes,StandardCharsets.UTF_8);if(text.startsWith("\uFEFF"))text=text.substring(1);
        List<List<String>> records=DataTable.parseCsv(text);
        if(records.size()<2)throw new IllegalArgumentException("Expected KB header and description row");
        List<String> names=records.getFirst().stream().map(String::strip).toList();
        if(names.stream().anyMatch(String::isBlank) || new java.util.HashSet<>(names).size()!=names.size())throw new IllegalArgumentException("Blank/duplicate KB column name");
        for(int i=1;i<records.size();i++)if(records.get(i).size()!=names.size())throw new IllegalArgumentException("Malformed KB record "+(i+1));
        int riskIndex=names.indexOf(risk);
        if(riskIndex<0)throw new IllegalArgumentException("Configured risk column is absent");
        riskName=risk; riskDescription=records.get(1).get(riskIndex);
        List<String> outcomes=new ArrayList<>();
        for(int row=2;row<records.size();row++){
            String label=records.get(row).get(riskIndex).strip();outcomes.add(label);
            if(!missing(label))counts.merge(label,1,Integer::sum);
        }
        labels=List.copyOf(outcomes);
        List<Feature> selected=new ArrayList<>();
        for(int column=0;column<names.size();column++){
            String name=names.get(column);
            if(column==riskIndex || name.equalsIgnoreCase(longitude) || name.equalsIgnoreCase(latitude))continue;
            List<String> values=new ArrayList<>();boolean numeric=true;
            for(int row=2;row<records.size();row++){
                String value=records.get(row).get(column).strip();values.add(value);
                if(!missing(value))try{Double.parseDouble(value);}catch(NumberFormatException ex){numeric=false;}
            }
            String description=records.get(1).get(column);
            boolean climate=java.util.regex.Pattern.compile("(?i)\\b(temperature|precipitation|evapotranspiration|evaporation|aridity)\\b")
                    .matcher(name+" "+description).find();
            selected.add(new Feature(selected.size(),name,description,numeric,climate,List.copyOf(values)));
        }
        features=List.copyOf(selected);
        if(features.isEmpty())throw new IllegalArgumentException("No eligible environmental variables");
    }
    public int featureCount(){return features.size();}
    public int rowCount(){return labels.size();}
    public String hash(){return hash;}
    public String file(){return file;}
    private static boolean missing(String value){
        if(MISSING.contains(value.toLowerCase(Locale.ROOT)))return true;
        try{return !Double.isFinite(Double.parseDouble(value));}catch(NumberFormatException ex){return false;}
    }
    private Feature feature(int index){if(index<0 || index>=features.size())throw new IllegalArgumentException("Unknown environmental column index "+index);return features.get(index);}
    private String label(String group){return switch(group){case "HIGH"->highLabel;case "LOW"->lowLabel;default->throw new IllegalArgumentException("Choose HIGH or LOW");};}
    private Map<String,Object> metadata(){
        Map<String,Object> result=new LinkedHashMap<>();result.put("source",file);result.put("sha256",hash);result.put("dataset_rows",rowCount());
        result.put("high_risk_label",highLabel);result.put("low_risk_label",lowLabel);result.put("class_counts",counts);
        result.put("missing_risk_labels",labels.stream().filter(RiskImportanceTools::missing).count());
        result.put("limits","Descriptive characterization of existing labels, not causal importance, SHAP, predictive validation or scenario simulation. "
                +"These environmental variables helped construct the risk labels; their class associations are not independent validation. "
                +"High biodiversity, productivity or tree cover may represent fragile assets to preserve, not harmful pressures to reduce.");
        return result;
    }
    public Map<String,Object> catalog(){
        Map<String,Object> result=metadata();result.put("risk_target",Map.of("name",riskName,"description",riskDescription));
        result.put("columns",features.stream().map(f->Map.<String,Object>of("index",f.index,"name",f.name,"description",f.description,
                "type",f.numeric?"numeric":"categorical","climate_scope",f.climate)).toList());
        result.put("climate_scope_rule","Name/description contains temperature, precipitation, evapotranspiration, evaporation or aridity. Inspect exact membership before interpreting a climate-only ranking.");
        result.put("numerical_scenario_simulation_available",false);
        return result;
    }
    public Map<String,Object> describe(int index){
        Feature f=feature(index);return Map.of("index",index,"name",f.name,"description",f.description,"type",f.numeric?"numeric":"categorical","climate_scope",f.climate);
    }
    private static Map<String,Object> numericStats(List<Double> values,int total){
        Map<String,Object> result=new LinkedHashMap<>();result.put("valid_numeric_rows",values.size());result.put("missing_or_non_numeric_rows",total-values.size());
        if(values.isEmpty()){result.put("mean",null);result.put("median",null);result.put("population_sd",null);return result;}
        BigDecimal sum=BigDecimal.ZERO;for(double value:values)sum=sum.add(BigDecimal.valueOf(value));
        double mean=sum.divide(BigDecimal.valueOf(values.size()),MathContext.DECIMAL128).doubleValue();
        double[] sorted=values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        double variance=0;for(double value:values)variance+=(value-mean)*(value-mean);
        result.put("mean",mean);result.put("median",UtilsDTO.percentile(sorted,50));
        result.put("population_sd",Math.sqrt(variance/values.size()));result.put("min",sorted[0]);result.put("max",sorted[sorted.length-1]);
        return result;
    }
    public Map<String,Object> featureProfile(int index){
        Feature f=feature(index);if(cache.containsKey(index))return cache.get(index);
        List<Double> population=new ArrayList<>(),high=new ArrayList<>(),low=new ArrayList<>();
        for(int row=0;row<rowCount();row++){
            String value=f.values.get(row);if(missing(value) || !f.numeric)continue;
            double number=Double.parseDouble(value);population.add(number);
            if(labels.get(row).equals(highLabel))high.add(number);if(labels.get(row).equals(lowLabel))low.add(number);
        }
        Map<String,Object> all=numericStats(population,rowCount()),h=numericStats(high,counts.getOrDefault(highLabel,0)),l=numericStats(low,counts.getOrDefault(lowLabel,0));
        Map<String,Object> result=new LinkedHashMap<>(describe(index));result.put("population",all);result.put("high_risk",h);result.put("low_risk",l);
        Double contrast=null;
        if(!high.isEmpty() && !low.isEmpty() && ((Number)all.get("population_sd")).doubleValue()>0){
            contrast=(((Number)h.get("mean")).doubleValue()-((Number)l.get("mean")).doubleValue())/((Number)all.get("population_sd")).doubleValue();
        }
        result.put("standardised_high_minus_low",contrast);
        result.put("contrast_formula","(high-risk mean - low-risk mean) / population SD; signed class separation, not a causal or predictive importance score");
        result.put("direction",contrast==null?"undefined":contrast>0?"higher_in_high_risk":contrast<0?"higher_in_low_risk":"equal_class_means");
        Map<String,Object> legacy=new LinkedHashMap<>();
        boolean reproducible=f.numeric && population.size()==rowCount() && !high.isEmpty();
        legacy.put("available",reproducible);
        if(reproducible){
            // Deliberately reproduce StatisticalExplainer.explainClass(): its caller
            // passes unsorted column values to percentile(), which expects sorting.
            double positional=UtilsDTO.percentile(population.stream().mapToDouble(Double::doubleValue).toArray(),50);
            double average=((Number)h.get("mean")).doubleValue();boolean selected=average>=positional;
            legacy.put("threshold",positional);legacy.put("selected",selected);
            legacy.put("score",selected?(positional!=0?(average-positional)/positional:average-positional):null);
            legacy.put("true_population_median",all.get("median"));
        }else legacy.put("reason","Legacy reproduction requires a complete numeric column and a non-empty high-risk class");
        legacy.put("method_note","Exact legacy unsorted positional threshold, not a true median. Score is not a contribution percentage. "
                +"A variable not selected by this rule is not thereby an indirect causal driver.");
        result.put("legacy_characterisation",legacy);
        if(!f.numeric)result.put("note","No numeric class means are calculated for categorical text values");
        Map<String,Object> immutable=java.util.Collections.unmodifiableMap(result);cache.put(index,immutable);return immutable;
    }
    public Map<String,Object> profile(String group){
        String selected=label(group);Map<String,Object> result=metadata();int n=counts.getOrDefault(selected,0);
        result.put("group",group);result.put("class_label",selected);result.put("class_rows",n);
        result.put("percent_of_dataset",rowCount()==0?null:100.0*n/rowCount());
        List<Map<String,Object>> columns=new ArrayList<>();
        for(Feature f:features){
            Map<String,Object> values=featureProfile(f.index);Map<String,Object> item=new LinkedHashMap<>(Map.of("index",f.index,"name",f.name,"type",f.numeric?"numeric":"categorical","climate_scope",f.climate));
            item.put("class_statistics",values.get(group.equals("HIGH")?"high_risk":"low_risk"));
            item.put("population_statistics",values.get("population"));columns.add(item);
        }
        result.put("variables",columns);return result;
    }
    @SuppressWarnings("unchecked") public Map<String,Object> rank(String method,String scope){
        if(!List.of("LEGACY","CONTRAST").contains(method))throw new IllegalArgumentException("Choose LEGACY or CONTRAST ranking");
        if(!List.of("ALL","CLIMATE").contains(scope))throw new IllegalArgumentException("Choose ALL or CLIMATE scope");
        Map<String,Object> result=metadata();result.put("method",method);result.put("scope",scope);
        List<Map<String,Object>> ranked=new ArrayList<>(),notRanked=new ArrayList<>();
        for(Feature f:features){
            if(scope.equals("CLIMATE") && !f.climate)continue;
            Map<String,Object> values=featureProfile(f.index);Map<String,Object> legacy=(Map<String,Object>)values.get("legacy_characterisation");
            Double score=method.equals("LEGACY")?(Boolean.TRUE.equals(legacy.get("available")) && Boolean.TRUE.equals(legacy.get("selected"))?((Number)legacy.get("score")).doubleValue():null)
                    :(Double)values.get("standardised_high_minus_low");
            Map<String,Object> item=new LinkedHashMap<>(Map.of("index",f.index,"name",f.name,"type",f.numeric?"numeric":"categorical","climate_scope",f.climate));item.put("score",score);
            item.put("high_risk_mean",((Map<?,?>)values.get("high_risk")).get("mean"));item.put("low_risk_mean",((Map<?,?>)values.get("low_risk")).get("mean"));
            item.put("population_median",((Map<?,?>)values.get("population")).get("median"));
            item.put("legacy_threshold",legacy.get("threshold"));item.put("direction",values.get("direction"));
            if(score==null){item.put("reason",method.equals("LEGACY")?"Not selected or unavailable under the legacy rule":"Undefined class contrast");notRanked.add(item);}
            else ranked.add(item);
        }
        ranked.sort(Comparator.<Map<String,Object>>comparingDouble(v->{double score=((Number)v.get("score")).doubleValue();return method.equals("CONTRAST")?Math.abs(score):score;})
                .reversed().thenComparingInt(v->((Number)v.get("index")).intValue()));
        result.put("ranking",ranked);result.put("not_ranked",notRanked);
        result.put("tie_note","Ties are kept in catalog order; a tied score does not establish a unique priority ordering.");
        result.put("ranking_rule",method.equals("LEGACY")?"Original high-risk characterisation: descending legacy score for selected variables. "
                +"The threshold is an UNSORTED positional lookup, not a true population median. Values depend on record order."
                :"Descending ABSOLUTE standardised high-minus-low mean contrast. Signs retained. This is observed class separation, not an intervention effect or predictive feature importance.");
        result.put("climate_members",features.stream().filter(f->f.climate).map(f->f.name).toList());
        return result;
    }
}
