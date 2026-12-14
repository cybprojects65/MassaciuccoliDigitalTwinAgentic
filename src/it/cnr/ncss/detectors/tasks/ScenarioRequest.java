package it.cnr.ncss.detectors.tasks;

import java.util.*;
import java.util.regex.*;
import it.cnr.ncss.detectors.tasks.ScenarioData.Role;

/** Checks proposals against explicit quantities or the user-authorised 50% relative default. */
public final class ScenarioRequest {
    public record Change(Role role,String mode,double value,double from,double to){}
    private static final double DEFAULT_RELATIVE_CHANGE_PERCENT = 50d;
    private record Constraint(String clause, List<Double> numbers,boolean range,boolean percent,int direction,boolean assumed){}
    private final Map<Role,Constraint> requested=new LinkedHashMap<>();
    private static final Pattern NUMBER=Pattern.compile("[+-]?(?:\\d+(?:\\.\\d+)?|\\.\\d+)");
    public ScenarioRequest(String question){
        String text=question.toLowerCase(Locale.ROOT).replace('\u2212','-');
        for(String clause:text.split("[,;]|\\b(?:and|but)\\b")){
            for(Role role:Role.values())if(mentions(clause,role)){
                if(requested.containsKey(role))throw new IllegalArgumentException("Multiple clauses for "+role+" need an unambiguous single scenario");
                List<Double> numbers=new ArrayList<>();Matcher m=NUMBER.matcher(clause);while(m.find())numbers.add(Double.parseDouble(m.group()));
                if(clause.contains("half")){if(!numbers.isEmpty())throw new IllegalArgumentException("Ambiguous half and numerical quantity");numbers.add(50d);}
                boolean down=clause.matches(".*\\b(decreas\\w*|declin\\w*|reduc\\w*|lower\\w*|loss|fall\\w*)\\b.*");
                boolean up=clause.matches(".*\\b(increas\\w*|higher|ris(?:e|es|ing)|grow\\w*)\\b.*");
                int direction=down==up?0:down?-1:1;
                boolean range=clause.matches(".*\\bfrom\\b.*\\bto\\b.*");
                boolean assumed=numbers.isEmpty() && !range && direction!=0;
                if(assumed)numbers.add(DEFAULT_RELATIVE_CHANGE_PERCENT);
                requested.put(role,new Constraint(clause,List.copyOf(numbers),range,assumed||clause.contains("%")||clause.contains("percent")||clause.contains("half"),direction,assumed));
            }
        }
        if(requested.isEmpty())throw new IllegalArgumentException("No supported scenario variables identified; specify variable changes and their direction");
    }
    private static boolean mentions(String s,Role r){return switch(r){case TREE_COVER->s.contains("tree cover");case GRASSLAND->s.contains("grassland");case TEMPERATURE->s.contains("temperature");case PRECIPITATION->s.contains("precipitation")||s.contains("rainfall");case EVAPOTRANSPIRATION->s.contains("evapotranspiration");case LAND_USE_CHANGE->s.contains("land use change")||s.contains("land-use change");case BIODIVERSITY->s.contains("biodiversity")||s.contains("species richness");};}
    public List<Map<String,Object>> assumptions(){
        List<Map<String,Object>> result=new ArrayList<>();
        requested.forEach((role,c)->{if(c.assumed)result.add(Map.of("role",role.name(),"mode","BY_PERCENT","value",c.direction*DEFAULT_RELATIVE_CHANGE_PERCENT,
            "reason","No magnitude specified; the user-authorised default is a 50% relative variation in the stated direction"));});
        return List.copyOf(result);
    }
    public boolean assumed(Role role){Constraint c=requested.get(role);if(c==null)throw new IllegalArgumentException("Variable not requested");return c.assumed;}
    public Set<Role> roles(){return Collections.unmodifiableSet(requested.keySet());}
    public List<String> missingQuantities(){List<String> missing=new ArrayList<>();requested.forEach((role,c)->{if(c.numbers.size()!=(c.range?2:1)||(!c.range&&c.direction==0))missing.add(role.name());});return missing;}
    /** The requested input-direction values, before any stored-indicator conversion. */
    public List<Change> requestedChanges(){
        if(!missingQuantities().isEmpty())throw new IllegalArgumentException("Clarify the ambiguous directions or endpoints before proposing changes");
        List<Change> result=new ArrayList<>();
        requested.forEach((role,c)->{
            String mode=c.range?(role==Role.BIODIVERSITY&&c.percent?"RANGE_PERCENT":"RANGE_UNITS"):(c.percent?"BY_PERCENT":"BY_UNITS");
            Change change=c.range?new Change(role,mode,0,c.numbers.get(0),c.numbers.get(1)):
                new Change(role,mode,c.direction*Math.abs(c.numbers.getFirst()),0,0);
            validate(change);result.add(change);
        });
        return List.copyOf(result);
    }
    /** Correlate role, mode and numeric arguments in each native JSON-schema branch. */
    static Map<String,Object> argumentSchema(Change change){
        Map<String,Object> fields=new LinkedHashMap<>();
        fields.put("role",Map.of("type","string","enum",List.of(change.role.name())));
        fields.put("mode",Map.of("type","string","enum",List.of(change.mode)));
        if(change.mode.startsWith("RANGE")){
            fields.put("from",Map.of("type","number","enum",List.of(change.from)));
            fields.put("to",Map.of("type","number","enum",List.of(change.to)));
        }else fields.put("value",Map.of("type","number","enum",List.of(change.value)));
        return fields;
    }
    public void validate(Change change){
        if(!Double.isFinite(change.value)||!Double.isFinite(change.from)||!Double.isFinite(change.to))throw new IllegalArgumentException("Finite scenario quantities required");
        Constraint c=requested.get(change.role);if(c==null)throw new IllegalArgumentException("Variable not requested: "+change.role);
        if(!missingQuantities().isEmpty())throw new IllegalArgumentException("Clarify missing/ambiguous magnitudes for "+missingQuantities()+"; do not simulate a partial scenario");
        if(c.clause.contains("fahrenheit") || c.clause.contains("°f") || c.clause.contains("percentage point"))throw new IllegalArgumentException("Specify Celsius changes or supported relative percentages; this unit needs explicit conversion");
        String mode=c.range?(change.role==Role.BIODIVERSITY&&c.percent?"RANGE_PERCENT":"RANGE_UNITS"):(c.percent?"BY_PERCENT":"BY_UNITS");
        if(!mode.equals(change.mode))throw new IllegalArgumentException("Quantity requires "+mode+" for "+change.role+"; by-percent changes differ from percentage-point ranges");
        if(c.range){if(Double.compare(change.from,c.numbers.get(0))!=0 || Double.compare(change.to,c.numbers.get(1))!=0)throw new IllegalArgumentException("Range endpoints must match the request exactly");}
        else{double expected=c.direction*Math.abs(c.numbers.getFirst());if(Double.compare(change.value,expected)!=0)throw new IllegalArgumentException("Signed change must equal the requested or default quantity: "+expected+" for "+change.role+". Keep the requested input direction; the execution tool alone converts loss-indicator signs. Never convert percentages to fractions.");}
        if((change.role==Role.GRASSLAND || change.role==Role.LAND_USE_CHANGE) && !(mode.equals("BY_PERCENT")&&change.value<=0&&change.value>=-100))throw new IllegalArgumentException("Categorical grassland/land-use-change inputs support prevalence reductions only; clarify a different intervention");
        if(mode.equals("BY_PERCENT")&&change.value < -100)throw new IllegalArgumentException("Relative decrease cannot exceed the entire quantity");
        if(mode.equals("RANGE_PERCENT")&&(change.from<0 || change.to<0))throw new IllegalArgumentException("Richness percentages must be nonnegative");
    }
}
