package it.cnr.ncss.detectors.tasks;

import java.util.*;
import it.cnr.ncss.detectors.tasks.ScenarioData.Role;
import it.cnr.ncss.detectors.tasks.ScenarioRequest.Change;

/** Request-local paired experiments and descriptive comparisons; all rows remain outside the LLM. */
public final class RiskComparisonTools {
    private final ScenarioData data;
    private final RiskComparisonRequest request;
    private final Map<String,ScenarioEngine> scenarios=new LinkedHashMap<>();
    private final byte[] bytes;
    private final String longitude,latitude,low;
    private RiskImportanceTools profiles;
    private Map<String,Object> comparison,modelInfo;
    private final SharedModel model;

    public static RiskComparisonTools fromCsv(byte[] bytes,String file,String longitude,String latitude,
            String risk,String high,String low,ScenarioModel model,String question)throws Exception {
        return new RiskComparisonTools(bytes,file,longitude,latitude,risk,high,low,model,question);
    }
    private RiskComparisonTools(byte[] bytes,String file,String longitude,String latitude,String risk,String high,String low,
            ScenarioModel delegate,String question)throws Exception {
        this.bytes=bytes.clone();this.longitude=longitude;this.latitude=latitude;this.low=low;
        data=ScenarioData.fromCsv(bytes,file,longitude,latitude,risk,high);request=new RiskComparisonRequest(question);model=new SharedModel(delegate);
        if(!request.observed())for(String side:List.of("A","B"))scenarios.put(side,new ScenarioEngine(data,model,request.canonical(side)));
    }
    public ScenarioData data(){return data;}
    public boolean observed(){return request.observed();}
    public ScenarioEngine scenario(String side){RiskComparisonRequest.validateSide(side);if(observed())throw new IllegalStateException("This request compares observed patterns, not specified numerical interventions");return scenarios.get(side);}
    public boolean ready(){return comparison!=null;}
    public boolean checked(){return !observed()&&scenarios.values().stream().allMatch(ScenarioEngine::checked);}
    public boolean prepared(){return modelInfo!=null;}
    public boolean bothRan(){return !observed()&&scenarios.values().stream().allMatch(ScenarioEngine::ran);}
    public Map<String,Object> catalog(){Map<String,Object> out=new LinkedHashMap<>(data.catalog());out.put("comparison_request",request.describe());return out;}
    public Map<String,Object> plans(){Map<String,Object> out=new LinkedHashMap<>();out.put("request",request.describe());scenarios.forEach((side,engine)->out.put(side,engine.plan()));return out;}
    public Map<String,Object> change(String side,Role role,String mode,double value){Map<String,Object> out=scenario(side).change(new Change(role,mode,value,0,0));comparison=null;return out;}
    public Map<String,Object> clear(String side,Role role){Map<String,Object> out=scenario(side).clear(role);comparison=null;return out;}
    public Map<String,Object> check(String side){return scenario(side).check();}
    public Map<String,Object> prepare()throws Exception {
        if(!checked())throw new IllegalStateException("CHECK both complete alternatives before MODEL");
        modelInfo=scenario("A").prepare();scenario("B").prepare();return modelInfo;
    }
    public Map<String,Object> run(String side)throws Exception {
        if(!checked()||!prepared())throw new IllegalStateException("CHECK both alternatives and prepare the shared MODEL first");
        comparison=null;return scenario(side).run();
    }
    @SuppressWarnings("unchecked") public Map<String,Object> compare(){
        if(!bothRan())throw new IllegalStateException("RUN both current alternatives before COMPARE");
        Map<String,Object> a=scenario("A").result(),b=scenario("B").result();
        if(!a.get("reference_predicted_class_counts").equals(b.get("reference_predicted_class_counts")))throw new IllegalStateException("Paired experiments did not reproduce the same observed-input baseline");
        int countA=((Map<String,Integer>)a.get("scenario_predicted_class_counts")).getOrDefault(data.high(),0);
        int countB=((Map<String,Integer>)b.get("scenario_predicted_class_counts")).getOrDefault(data.high(),0);
        Map<String,Object> out=new LinkedHashMap<>();out.put("mode","PAIRED_SCENARIOS");out.put("source_sha256",data.hash());out.put("dataset_rows",data.rows());out.put("request",request.describe());out.put("model",modelInfo);
        out.put("A",summary("A",a));out.put("B",summary("B",b));
        out.put("higher_predicted_high_risk_share",countA==countB?"TIE":countA>countB?"A":"B");
        out.put("A_minus_B_high_risk_cells",countA-countB);out.put("A_minus_B_high_risk_share_percentage_points",100d*(countA-countB)/data.rows());
        out.put("comparison_metric","Same fitted model, complete dataset and observed-input reference in both alternatives; compare predicted high-risk cell shares. A tie concerns that metric only; other class counts may differ. This is not a causal ranking, ecosystem-collapse probability, measured resilience or a validated mitigation-effect comparison.");
        comparison=out;return comparison;
    }
    private Map<String,Object> summary(String side,Map<String,Object> result){
        Map<String,Object> out=new LinkedHashMap<>();out.put("original_alternative",request.text(side));
        for(String key:List.of("reference_predicted_class_counts","scenario_predicted_class_counts","reference_high_risk_share_percent","scenario_high_risk_share_percent","high_risk_share_change_percentage_points","relative_high_risk_count_change_percent","cells_changing_class","scenario_check"))out.put(key,result.get(key));return out;
    }
    public Map<String,Object> associations()throws Exception {
        if(!observed())throw new IllegalStateException("This directed request requires paired numerical scenarios");
        if(profiles==null)profiles=RiskImportanceTools.fromCsv(bytes,data.file(),longitude,latitude,data.risk(),data.high(),low);
        Map<String,Object> out=new LinkedHashMap<>();out.put("mode","OBSERVED_CLASS_COMPARISON");out.put("source_sha256",data.hash());out.put("dataset_rows",data.rows());out.put("request",request.describe());
        for(String side:List.of("A","B")){
            List<Map<String,Object>> features=new ArrayList<>();
            for(Role role:request.roles(side)){
                String name=data.variable(role).name();int index=-1;
                @SuppressWarnings("unchecked") List<Map<String,Object>> columns=(List<Map<String,Object>>)profiles.catalog().get("columns");
                for(Map<String,Object> column:columns)if(name.equals(column.get("name")))index=((Number)column.get("index")).intValue();
                if(index<0)throw new IllegalStateException("Cannot map observed comparison feature "+name);
                Map<String,Object> profile=new LinkedHashMap<>(profiles.featureProfile(index));
                // This comparison uses CONTRAST only; do not expose an unrelated legacy score.
                profile.remove("legacy_characterisation");profile.put("role",role.name());features.add(profile);
            }
            features.sort(Comparator.comparingDouble((Map<String,Object> f)->f.get("standardised_high_minus_low") instanceof Number n?Math.abs(n.doubleValue()):Double.NEGATIVE_INFINITY).reversed());
            out.put(side,Map.of("original_alternative",request.text(side),"features",features));
        }
        out.put("method","Signed (high-risk mean - low-risk mean) / population standard deviation; features within each side ordered by absolute contrast. No synthetic group score or intervention was computed.");
        out.put("limits","Descriptive comparison of the existing risk labels, not predictive importance, causal contributions, effectiveness of conservation/restoration, or measured resilience. Conservation does not specify a numerical richness increase. Biodiversity and vegetation can be fragile assets to preserve. No numerical scenario was simulated in this mode.");
        comparison=out;return comparison;
    }
    public Map<String,Object> result(){if(comparison==null)throw new IllegalStateException("Complete COMPARE or ASSOCIATIONS before FINISH");return comparison;}

    /** Each request owns one mutable predictor; both alternatives share the exact same fitted instance. */
    private static final class SharedModel implements ScenarioModel {
        private final ScenarioModel delegate;private Map<String,Object> info;private String hash;
        SharedModel(ScenarioModel delegate){this.delegate=Objects.requireNonNull(delegate);}
        public Map<String,Object> prepare(ScenarioData data)throws Exception {
            if(info==null){info=delegate.prepare(data);hash=data.hash();}else if(!hash.equals(data.hash()))throw new IllegalStateException("Cannot share a model across dataset snapshots");return info;
        }
        public List<String> predict(List<List<Object>> rows)throws Exception {if(info==null)throw new IllegalStateException("Prepare model first");return delegate.predict(rows);}
    }
}
