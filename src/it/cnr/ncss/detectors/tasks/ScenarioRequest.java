package it.cnr.ncss.detectors.tasks;

import java.util.*;
import java.util.regex.*;
import it.cnr.ncss.detectors.tasks.ScenarioData.Role;

/** Checks tool proposals against explicit user quantities. Does not select or execute tools. */
public final class ScenarioRequest {
    public record Change(Role role,String mode,double value,double from,double to){}
    private record Constraint(String clause, List<Double> numbers,boolean range,boolean percent,int direction){}
    private final Map<Role,Constraint> requested=new LinkedHashMap<>();
    private static final Pattern NUMBER=Pattern.compile("[+-]?(?:\\d+(?:\\.\\d+)?|\\.\\d+)");
    public ScenarioRequest(String question){
        String text=question.toLowerCase(Locale.ROOT).replace('\u2212','-');
        for(String clause:text.split("[,;]|\\b(?:and|but)\\b")){
            for(Role role:Role.values())if(mentions(clause,role)){
                if(requested.containsKey(role))throw new IllegalArgumentException("Multiple clauses for "+role+" need an unambiguous single scenario");
                List<Double> numbers=new ArrayList<>();Matcher m=NUMBER.matcher(clause);while(m.find())numbers.add(Double.parseDouble(m.group()));
                if(clause.contains("half")){if(!numbers.isEmpty())throw new IllegalArgumentException("Ambiguous half and numerical quantity");numbers.add(50d);}
                int direction=clause.matches(".*\\b(decreas\\w*|declin\\w*|reduc\\w*|lower\\w*|loss|fall\\w*)\\b.*")?-1:
                    clause.matches(".*\\b(increas\\w*|higher|ris\\w*|grow\\w*)\\b.*")?1:0;
                requested.put(role,new Constraint(clause,List.copyOf(numbers),clause.matches(".*\\bfrom\\b.*\\bto\\b.*"),clause.contains("%")||clause.contains("percent")||clause.contains("half"),direction));
            }
        }
        if(requested.isEmpty())throw new IllegalArgumentException("No supported scenario variables identified; specify explicit variable changes");
    }
    private static boolean mentions(String s,Role r){return switch(r){case TREE_COVER->s.contains("tree cover");case GRASSLAND->s.contains("grassland");case TEMPERATURE->s.contains("temperature");case PRECIPITATION->s.contains("precipitation")||s.contains("rainfall");case EVAPOTRANSPIRATION->s.contains("evapotranspiration");case BIODIVERSITY->s.contains("biodiversity")||s.contains("species richness");};}
    public Set<Role> roles(){return Collections.unmodifiableSet(requested.keySet());}
    public List<String> missingQuantities(){List<String> missing=new ArrayList<>();requested.forEach((role,c)->{if(c.numbers.size()!=(c.range?2:1)||(!c.range&&c.direction==0))missing.add(role.name());});return missing;}
    public void validate(Change change){
        Constraint c=requested.get(change.role);if(c==null)throw new IllegalArgumentException("Variable not requested: "+change.role);
        if(!missingQuantities().isEmpty())throw new IllegalArgumentException("Clarify missing/ambiguous magnitudes for "+missingQuantities()+"; do not simulate a partial scenario");
        if(c.clause.contains("fahrenheit") || c.clause.contains("°f") || c.clause.contains("percentage point"))throw new IllegalArgumentException("Specify Celsius changes or supported relative percentages; this unit needs explicit conversion");
        String mode=c.range?(change.role==Role.BIODIVERSITY&&c.percent?"RANGE_PERCENT":"RANGE_UNITS"):(c.percent?"BY_PERCENT":"BY_UNITS");
        if(!mode.equals(change.mode))throw new IllegalArgumentException("Quantity requires "+mode+" for "+change.role+"; by-percent changes differ from percentage-point ranges");
        if(c.range){if(Double.compare(change.from,c.numbers.get(0))!=0 || Double.compare(change.to,c.numbers.get(1))!=0)throw new IllegalArgumentException("Range endpoints must match the request exactly");}
        else{double expected=c.direction*Math.abs(c.numbers.getFirst());if(Double.compare(change.value,expected)!=0)throw new IllegalArgumentException("Signed change must equal the explicit requested quantity: "+expected);}
        if(change.role==Role.TEMPERATURE && !mode.endsWith("UNITS"))throw new IllegalArgumentException("Temperature requires degrees, not relative percentages");
        if(change.role==Role.GRASSLAND && !(mode.equals("BY_PERCENT")&&change.value<=0&&change.value>=-100))throw new IllegalArgumentException("Binary grassland supports explicit prevalence reductions only; clarify a different intervention");
        if(mode.equals("BY_PERCENT")&&change.value < -100)throw new IllegalArgumentException("Relative decrease cannot exceed the entire quantity");
        if(mode.equals("RANGE_PERCENT")&&(change.from<0 || change.to<0))throw new IllegalArgumentException("Richness percentages must be nonnegative");
    }
}
