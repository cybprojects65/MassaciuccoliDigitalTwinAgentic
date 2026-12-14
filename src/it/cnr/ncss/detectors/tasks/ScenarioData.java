package it.cnr.ncss.detectors.tasks;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Immutable complete numeric KB snapshot; coordinates excluded and outcome kept separate. */
public final class ScenarioData {
    public enum Role {TREE_COVER,GRASSLAND,TEMPERATURE,PRECIPITATION,EVAPOTRANSPIRATION,BIODIVERSITY,LAND_USE_CHANGE}
    public record Variable(Role role,int index,String name,String description,boolean proxy,boolean loss,double min,double max){}
    private final String file,hash,risk,high;
    private final List<String> features,descriptions,labels;
    private final List<List<Object>> training;
    private final Map<Role,Variable> roles=new LinkedHashMap<>();
    public static ScenarioData fromCsv(byte[] bytes,String file,String longitude,String latitude,String risk,String high)throws Exception{
        return new ScenarioData(bytes,file,longitude,latitude,risk,high);
    }
    private ScenarioData(byte[] bytes,String file,String longitude,String latitude,String risk,String high)throws Exception{
        this.file=file;this.risk=risk;this.high=high;hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String text=new String(bytes,StandardCharsets.UTF_8);if(text.startsWith("\uFEFF"))text=text.substring(1);
        List<List<String>> records=DataTable.parseCsv(text);if(records.size()<3)throw new IllegalArgumentException("Expected numeric KB header, definition row and data");
        List<String> names=records.getFirst().stream().map(String::strip).toList();int outcome=names.indexOf(risk);
        if(outcome<0 || new java.util.HashSet<>(names).size()!=names.size())throw new IllegalArgumentException("Invalid or missing risk column");
        List<Integer> selected=new ArrayList<>();List<String> predictors=new ArrayList<>(),defs=new ArrayList<>();
        for(int i=0;i<names.size();i++)if(i!=outcome && !names.get(i).equalsIgnoreCase(longitude) && !names.get(i).equalsIgnoreCase(latitude)){selected.add(i);predictors.add(names.get(i));defs.add(records.get(1).get(i));}
        features=List.copyOf(predictors);descriptions=List.copyOf(defs);
        List<List<Object>> rows=new ArrayList<>();List<String> outcomes=new ArrayList<>();
        for(int r=2;r<records.size();r++){
            List<String> record=records.get(r);if(record.size()!=names.size())throw new IllegalArgumentException("Malformed KB record "+(r+1));
            String label=record.get(outcome).strip();if(label.isEmpty() || label.equalsIgnoreCase("NA"))throw new IllegalArgumentException("Missing target label; no rows were silently removed");
            List<Object> row=new ArrayList<>();
            for(int index:selected){double number;try{number=Double.parseDouble(record.get(index));}catch(NumberFormatException ex){throw new IllegalArgumentException("Scenario model requires the complete numeric KB; invalid value at record "+(r+1));}
                if(!Double.isFinite(number))throw new IllegalArgumentException("Non-finite model input at record "+(r+1));row.add(number);}
            row.add(label);rows.add(List.copyOf(row));outcomes.add(label);
        }
        training=List.copyOf(rows);labels=List.copyOf(outcomes);
        if(!labels.contains(high) || labels.stream().distinct().count()<2)throw new IllegalArgumentException("Expected configured high-risk label and at least two classes");
        for(int i=0;i<features.size();i++){
            String name=features.get(i),norm=name.toLowerCase(Locale.ROOT);Role role=null;
            if(norm.equals("tree cover density") || norm.equals("density of tree cover"))role=Role.TREE_COVER;
            else if(norm.equals("grassland presence") || norm.equals("presence of grassland"))role=Role.GRASSLAND;
            else if(norm.equals("temperature increase") || norm.contains("change in average temperature"))role=Role.TEMPERATURE;
            else if(norm.equals("precipitation loss") || norm.contains("change in precipitation"))role=Role.PRECIPITATION;
            else if(norm.equals("atmospheric aridity increase") || norm.contains("potential evapotranspiration"))role=Role.EVAPOTRANSPIRATION;
            else if(norm.equals("land use increase") || norm.contains("change in land use and cover") || norm.contains("change in land use and land cover"))role=Role.LAND_USE_CHANGE;
            else if(norm.equals("biodiversity") || norm.contains("number of species potentially"))role=Role.BIODIVERSITY;
            if(role!=null){double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;for(List<Object> row:training){double v=((Number)row.get(i)).doubleValue();min=Math.min(min,v);max=Math.max(max,v);}
                if(roles.containsKey(role))throw new IllegalArgumentException("Ambiguous scenario variable mapping for "+role);
                roles.put(role,new Variable(role,i,name,descriptions.get(i),norm.equals("precipitation loss") || norm.equals("atmospheric aridity increase"),norm.equals("precipitation loss"),min,max));}
        }
    }
    public Variable variable(Role role){Variable v=roles.get(role);if(v==null)throw new IllegalArgumentException("No unambiguous dataset variable for "+role);return v;}
    public int rows(){return training.size();} public int predictorCount(){return features.size();}
    public String hash(){return hash;}public String file(){return file;}public String risk(){return risk;}public String high(){return high;}
    public List<String> labels(){return labels;}public List<List<Object>> training(){return training;}
    public String[] modelNames(){List<String> names=new ArrayList<>(features);names.add(risk);return names.toArray(String[]::new);}
    public List<List<Object>> predictionRows(){List<List<Object>> rows=new ArrayList<>();for(List<Object> original:training){List<Object> row=new ArrayList<>(original);row.set(features.size(),null);rows.add(row);}return rows;}
    public Map<String,Object> describe(Role role){Variable v=variable(role);Map<String,Object> result=new LinkedHashMap<>();result.put("role",role.name());result.put("name",v.name);result.put("description",v.description);
        result.put("training_min",v.min);result.put("training_max",v.max);result.put("indicator_proxy",v.proxy);
        result.put("semantics",v.loss?"Precipitation decreases are represented by increases in the stored loss indicator. Percent scenarios change the indicator, not calibrated physical rainfall.":v.proxy?"Evapotranspiration changes are represented by relative changes in the stored aridity indicator. This is a declared model-input proxy, not calibrated physical PET.":role==Role.GRASSLAND?"Binary presence: relative cover reduction removes a deterministic seed-42 random subset of existing presence cells, not fractional cell labels.":role==Role.LAND_USE_CHANGE?"Categorical land-use-change code: a reduction avoids change in a seed-42 random subset of nonzero coded cells, setting those cells to unchanged (zero). Retained category codes are never fractionally rescaled; this is a stylized prevalence intervention, not an area-weighted land-use forecast.":role==Role.BIODIVERSITY?"Potential species-richness proxy. From 100% to 70% means each observed cell's value scaled from 1.0 to 0.7; not assigning 70 species.":role==Role.TEMPERATURE?"Degrees change the stored temperature-change/anomaly variable; from 0 to 3 sets reference and scenario to those anomaly values. Relative percentages apply to that stored anomaly, not to absolute Celsius air temperature.":"Percentage-valued tree density: BY 70% multiplies by 1.70; FROM 30% TO 70% assigns 30 and 70 in the two hypothetical datasets. Relative increases leave zero-cover cells at zero.");return result;}
    public Map<String,Object> catalog(){Map<String,Object> result=new LinkedHashMap<>();result.put("source",file);result.put("sha256",hash);result.put("dataset_rows",rows());result.put("predictors",features);
        result.put("roles",roles.keySet().stream().map(this::describe).toList());result.put("actual_label_counts",count(labels));
        result.put("limits","Conditional random-forest surrogate scenarios, not causal forecasts. Unchanged predictors are held fixed; historical change/loss indicators are not automatically updated. Observed support limits are not physical bounds. Values outside training support are flagged, not hidden.");return result;}
    static Map<String,Integer> count(List<String> labels){Map<String,Integer> result=new LinkedHashMap<>();for(String label:labels)result.merge(label,1,Integer::sum);return result;}
}
