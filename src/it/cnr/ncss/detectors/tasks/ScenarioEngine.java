package it.cnr.ncss.detectors.tasks;

import java.util.*;
import it.cnr.ncss.detectors.tasks.ScenarioData.Role;
import it.cnr.ncss.detectors.tasks.ScenarioRequest.Change;

/** Request-local scenario state. Tool mutations invalidate prior checks and simulation evidence. */
public final class ScenarioEngine {
    private final ScenarioData data;private final ScenarioModel model;private final ScenarioRequest request;
    private final Map<Role,Change> changes=new LinkedHashMap<>();
    private List<List<Object>> reference,scenario; private Map<String,Object> check,result,modelInfo;
    private int revision=0,checked=-1,executed=-1;
    public ScenarioEngine(ScenarioData data,ScenarioModel model,String question){this.data=data;this.model=model;request=new ScenarioRequest(question);}
    public ScenarioData data(){return data;}
    public Set<Role> pendingRoles(){Set<Role> pending=new LinkedHashSet<>(request.roles());pending.removeAll(changes.keySet());return pending;}
    public List<Change> requestedChanges(){return request.requestedChanges();}
    public Set<Role> changedRoles(){return Collections.unmodifiableSet(changes.keySet());}
    public boolean checked(){return checked==revision;}
    public boolean prepared(){return modelInfo!=null;}
    public boolean ran(){return executed==revision&&result!=null;}
    public List<String> missingQuantities(){return request.missingQuantities();}
    public Map<String,Object> plan(){return Map.of("revision",revision,"required_roles",request.roles().stream().map(Enum::name).toList(),"missing_magnitudes",missingQuantities(),"default_assumptions",request.assumptions(),"requested_changes",missingQuantities().isEmpty()?requestedChanges().stream().map(c->Map.of("role",c.role().name(),"mode",c.mode(),"value",c.value(),"from",c.from(),"to",c.to())).toList():List.of(),"changes",changes.values().stream().map(c->Map.of("role",c.role().name(),"mode",c.mode(),"value",c.value(),"from",c.from(),"to",c.to())).toList());}
    public Map<String,Object> change(Change c){request.validate(c);data.variable(c.role());if(changes.containsKey(c.role()))throw new IllegalArgumentException("CLEAR this role before replacing its change");changes.put(c.role(),c);invalidate();return plan();}
    public Map<String,Object> clear(Role role){changes.remove(role);invalidate();return plan();}
    private void invalidate(){revision++;checked=-1;executed=-1;check=null;result=null;reference=null;scenario=null;}
    public Map<String,Object> check(){
        if(!missingQuantities().isEmpty())throw new IllegalArgumentException("Clarify magnitudes for "+missingQuantities()+" before simulation");
        if(!changes.keySet().equals(request.roles()))throw new IllegalArgumentException("Propose all requested roles before CHECK; required "+request.roles());
        reference=data.predictionRows();scenario=data.predictionRows();List<Map<String,Object>> transforms=new ArrayList<>();
        for(Change c:changes.values()){
            ScenarioData.Variable v=data.variable(c.role());int i=v.index(),clipped=0,changed=0;double beforeSum=0,afterSum=0;
            Set<Integer> removed=Set.of();
            if(c.role()==Role.GRASSLAND || c.role()==Role.LAND_USE_CHANGE){List<Integer> present=new ArrayList<>();for(int r=0;r<data.rows();r++){double value=num(reference,r,i);if(c.role()==Role.GRASSLAND && value!=0&&value!=1)throw new IllegalArgumentException("Grassland must be binary");if(c.role()==Role.LAND_USE_CHANGE && value!=0&&value!=0.5&&value!=1)throw new IllegalArgumentException("Unsupported land-use-change category; expected 0, 0.5 or 1");if(value>0)present.add(r);}
                Collections.shuffle(present,new Random(42));int n=(int)Math.round(present.size()*(-c.value()/100d));removed=new HashSet<>(present.subList(0,n));}
            for(int r=0;r<data.rows();r++){
                double observed=num(reference,r,i),a=observed,b;
                if(c.role()==Role.GRASSLAND || c.role()==Role.LAND_USE_CHANGE)b=removed.contains(r)?0:observed;
                else if(c.mode().equals("BY_PERCENT"))b=observed+Math.abs(observed)*(v.loss()?-c.value():c.value())/100d;
                else if(c.mode().equals("BY_UNITS"))b=observed+(v.loss()?-c.value():c.value());
                else if(c.mode().equals("RANGE_PERCENT")){a=observed*c.from()/100d;b=observed*c.to()/100d;}
                else{a=v.loss()?-c.from():c.from();b=v.loss()?-c.to():c.to();}
                if(c.role()==Role.TREE_COVER){double aa=Math.max(0,Math.min(100,a)),bb=Math.max(0,Math.min(100,b));if(aa!=a||bb!=b)clipped++;a=aa;b=bb;}
                if(!Double.isFinite(a)||!Double.isFinite(b)||((c.role()!=Role.TEMPERATURE)&& (a<0||b<0)))throw new IllegalArgumentException("Scenario implies invalid input for "+c.role()+"; clarify the change");
                reference.get(r).set(i,a);scenario.get(r).set(i,b);if(a!=b)changed++;beforeSum+=a;afterSum+=b;
            }
            Map<String,Object> t=new LinkedHashMap<>();t.put("role",c.role().name());t.put("magnitude_source",request.assumed(c.role())?"assumed_default":"user_specified");t.put("feature",v.name());t.put("mode",c.mode());t.put("value",c.value());t.put("from",c.from());t.put("to",c.to());t.put("reference_mean",beforeSum/data.rows());t.put("scenario_mean",afterSum/data.rows());t.put("cells_changed",changed);t.put("physically_clipped_cells",clipped);t.put("semantics",data.describe(c.role()).get("semantics"));
            if(c.role()==Role.GRASSLAND)t.put("intervention","Seed 42: remove a rounded random subset of existing grassland cells. This represents prevalence, not continuous within-cell cover.");
            if(c.role()==Role.LAND_USE_CHANGE)t.put("intervention","Seed 42: avoid change in a rounded random subset of affected cells, setting their category to unchanged (zero); retain all other category codes.");
            transforms.add(t);
        }
        check=new LinkedHashMap<>();check.put("revision",revision);check.put("rows",data.rows());check.put("default_assumptions",request.assumptions());check.put("transformations",transforms);check.put("reference_outside_support",support(reference));check.put("scenario_outside_support",support(scenario));check.put("unchanged_predictors","All other inputs, including historical tree/grass loss, held fixed. No temporal or causal dynamics inferred.");checked=revision;return check;
    }
    private Map<String,Object> support(List<List<Object>> matrix){Map<String,Object> out=new LinkedHashMap<>();Set<Integer> rows=new HashSet<>();for(Change c:changes.values()){ScenarioData.Variable v=data.variable(c.role());int n=0;for(int r=0;r<data.rows();r++){double x=num(matrix,r,v.index());if(x<v.min()||x>v.max()){n++;rows.add(r);}}out.put(v.name(),n);}out.put("distinct_cells",rows.size());out.put("meaning","Out-of-training-range inputs are retained; random forests do not reliably extrapolate. These counts are not forecast confidence.");return out;}
    public Map<String,Object> prepare()throws Exception{if(checked!=revision)throw new IllegalStateException("CHECK the current complete plan first");if(modelInfo==null)modelInfo=model.prepare(data);return modelInfo;}
    public Map<String,Object> run()throws Exception{
        if(checked!=revision||modelInfo==null)throw new IllegalStateException("CHECK and MODEL must succeed before RUN");
        List<String> actual=model.predict(data.predictionRows()),base=model.predict(reference),after=model.predict(scenario);
        validatePredictions(actual);validatePredictions(base);validatePredictions(after);
        int baseline=Collections.frequency(base,data.high()),future=Collections.frequency(after,data.high());
        Map<String,Object> out=new LinkedHashMap<>();out.put("revision",revision);out.put("rows",data.rows());out.put("model",modelInfo);out.put("scenario_check",check);out.put("observed_input_predicted_class_counts",counts(actual));out.put("reference_predicted_class_counts",counts(base));out.put("scenario_predicted_class_counts",counts(after));out.put("high_risk_label",data.high());out.put("reference_high_risk_share_percent",100d*baseline/data.rows());out.put("scenario_high_risk_share_percent",100d*future/data.rows());out.put("high_risk_share_change_percentage_points",100d*(future-baseline)/data.rows());out.put("relative_high_risk_count_change_percent",baseline==0?null:100d*(future-baseline)/baseline);
        out.put("metric_definition","Change in predicted high-risk cell count relative to the predicted reference count; not probability of ecosystem collapse. Undefined relative change when reference high-risk count is zero.");
        int transitions=0;for(int i=0;i<base.size();i++)if(!base.get(i).equals(after.get(i)))transitions++;out.put("cells_changing_class",transitions);
        result=out;executed=revision;return out;
    }
    private Map<String,Integer> counts(List<String> labels){Map<String,Integer> counts=new LinkedHashMap<>();for(String label:new TreeSet<>(data.labels()))counts.put(label,0);for(String label:labels)counts.merge(label,1,Integer::sum);return counts;}
    private void validatePredictions(List<String> labels){Set<String> accepted=new HashSet<>(data.labels());if(labels.size()!=data.rows() || labels.stream().anyMatch(x->!accepted.contains(x)))throw new IllegalStateException("Model returned invalid predictions");}
    private static double num(List<List<Object>> rows,int r,int i){return ((Number)rows.get(r).get(i)).doubleValue();}
    public Map<String,Object> result(){if(!ran())throw new IllegalStateException("RUN the current scenario before FINISH");return result;}
}
