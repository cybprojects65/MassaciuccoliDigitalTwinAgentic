package it.cnr.ncss.detectors.tasks;

import java.util.*;
import java.util.regex.*;
import it.cnr.ncss.detectors.tasks.ScenarioData.Role;

/** Retains the two original alternatives and validates tool proposals against their quantities. */
public final class RiskComparisonRequest {
    private final Map<String,String> alternatives = new LinkedHashMap<>(), canonical = new LinkedHashMap<>();
    private final Map<String,Set<Role>> roles = new LinkedHashMap<>();
    private final boolean observed;

    public RiskComparisonRequest(String question) {
        String q = question.replace('\u2212','-').replaceAll("(?i)tree-cover", "tree cover").replaceAll("(?i)land-use", "land use");
        Matcher split = Pattern.compile("(?i)\\b(?:against|versus|vs\\.?|or)\\b").matcher(q);
        if (!split.find()) {
            split = Pattern.compile("(?i)\\band\\s+(?=one\\b|a\\s+scenario\\b|another\\s+scenario\\b)").matcher(q);
            if (!split.find()) { split = Pattern.compile("(?i)\\band\\b").matcher(q); if (!split.find()) throw new IllegalArgumentException("Specify two alternatives to compare"); }
        }
        alternatives.put("A", q.substring(0,split.start()).strip());
        alternatives.put("B", q.substring(split.end()).strip());
        if (alternatives.values().stream().anyMatch(String::isBlank)) throw new IllegalArgumentException("Both comparison alternatives are required");
        String lower = q.toLowerCase(Locale.ROOT);
        observed = lower.contains("climate stress") || lower.contains("hydrological stress") || lower.contains("resilience")
                || lower.contains("conservation") || lower.matches("(?s).*contributes?\\s+more.*")
                && !Pattern.compile("\\d|increase|decrease|decline|reduce|lower").matcher(lower).find();
        for (String side : List.of("A","B")) {
            String text = alternatives.get(side); String normalised = explicitChanges(text);
            canonical.put(side,normalised);
            Set<Role> members = observed ? observedRoles(text) : new ScenarioRequest(normalised).roles();
            if (members.isEmpty()) throw new IllegalArgumentException("No supported environmental variables identified in alternative " + side);
            roles.put(side,Collections.unmodifiableSet(new LinkedHashSet<>(members)));
        }
    }

    private static String explicitChanges(String source) {
        // "higher ecosystem risk:" describes the comparison outcome, not the input direction.
        source=source.replaceFirst("(?is)^\\s*(?:which|what)\\b[^:]*:\\s*", "");
        Pattern p = Pattern.compile("(?i)\\b(biodiversity|species richness|tree cover|temperature|precipitation|evapotranspiration|land use change)\\s*\\(?\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*(°\\s*c|degrees?\\s*c|%)(?:\\))?");
        Matcher m = p.matcher(source); StringBuffer result = new StringBuffer();
        while (m.find()) {
            if(!m.group(2).startsWith("+")&&!m.group(2).startsWith("-")) {
                // An unsigned parenthesised amount uses the surrounding increase/decrease verb.
                m.appendReplacement(result,Matcher.quoteReplacement(m.group())); continue;
            }
            double value = Double.parseDouble(m.group(2));
            // Explicit signed shorthand is a delta, never an absolute endpoint.
            String replacement = m.group(1) + (value < 0 ? " decreases by " : " increases by ") + Math.abs(value) + m.group(3);
            m.appendReplacement(result,Matcher.quoteReplacement(replacement));
        }
        m.appendTail(result); return result.toString();
    }
    private static Set<Role> observedRoles(String text) {
        String s=text.toLowerCase(Locale.ROOT);Set<Role> r=new LinkedHashSet<>();
        if(s.contains("climate stress"))r.addAll(List.of(Role.TEMPERATURE,Role.EVAPOTRANSPIRATION,Role.PRECIPITATION));
        if(s.contains("hydrological stress"))r.addAll(List.of(Role.EVAPOTRANSPIRATION,Role.PRECIPITATION));
        if(s.contains("biodiversity")||s.contains("species richness"))r.add(Role.BIODIVERSITY);
        if(s.contains("tree cover"))r.add(Role.TREE_COVER);
        if(s.contains("temperature"))r.add(Role.TEMPERATURE);
        if(s.contains("precipitation")||s.contains("rainfall"))r.add(Role.PRECIPITATION);
        if(s.contains("evapotranspiration"))r.add(Role.EVAPOTRANSPIRATION);
        if(s.contains("land use change"))r.add(Role.LAND_USE_CHANGE);
        if(s.contains("grassland"))r.add(Role.GRASSLAND);
        return r;
    }
    public boolean observed(){return observed;}
    public String text(String side){validateSide(side);return alternatives.get(side);}
    public String canonical(String side){validateSide(side);return canonical.get(side);}
    public Set<Role> roles(String side){validateSide(side);return roles.get(side);}
    public Map<String,Object> describe(){
        List<Map<String,Object>> entries=new ArrayList<>();
        for(String side:List.of("A","B"))entries.add(Map.of("side",side,"original",text(side),"normalised_changes",canonical(side),"roles",roles(side).stream().map(Enum::name).toList()));
        return Map.of("mode",observed?"OBSERVED_CLASS_COMPARISON":"PAIRED_SCENARIOS","alternatives",entries,
            "policy","Directed numerical scenarios retain explicit amounts; unspecified amounts use 50% relative changes. Bare contributions, broad pressure groups, conservation and resilience receive observed class comparisons. Conservation does not imply increasing species richness. Climate group: temperature, aridity and precipitation loss; hydrological group: aridity and precipitation loss. No group causal effect or measured resilience is inferred.");
    }
    static void validateSide(String side){if(!List.of("A","B").contains(side))throw new IllegalArgumentException("Choose alternative A or B");}
}
