package it.cnr.ncss.detectors.tasks;
import java.util.Map;
/** Scientific backend; the controller sees bounded summaries, never complete rasters or occurrences. */
public interface ENMBackend {
    Map<String,Object> catalog() throws Exception;
    ENMTools load(String scientificName) throws Exception;
}
