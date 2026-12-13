package it.cnr.ncss.detectors.tasks;
import java.util.List;
import java.util.Map;
/** Model seam: production uses the existing Weka random forest; tests may inject a classifier. */
public interface ScenarioModel {
    Map<String,Object> prepare(ScenarioData data)throws Exception;
    List<String> predict(List<List<Object>> rows)throws Exception;
}
