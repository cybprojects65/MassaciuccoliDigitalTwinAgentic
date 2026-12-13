package it.cnr.ncss.detectors.tasks;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;
import it.cnr.ncss.detectors.models.RandomForestModel;

/** Existing Weka RF, dataset-keyed cache, held-out diagnostics and final refit on all rows. */
public final class RandomForestScenarioModel implements ScenarioModel {
    private record Cached(String key,RandomForestModel model,Map<String,Object> metrics) implements Serializable {private static final long serialVersionUID=1L;}
    private final Path cache;private RandomForestModel model;
    public RandomForestScenarioModel(Path cache){this.cache=cache;}
    @Override public Map<String,Object> prepare(ScenarioData data)throws Exception{
        String identity="scenario-rf-v1|weka-3.8.6|seed="+RandomForestModel.seed+"|trees="+RandomForestModel.niterations+"|"+data.hash()+"|"+Arrays.toString(data.modelNames());
        String key=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8)));
        Files.createDirectories(cache);Path path=cache.resolve("scenario_rf_"+key+".bin");
        if(Files.isRegularFile(path))try(ObjectInputStream in=new ObjectInputStream(Files.newInputStream(path))){Cached hit=(Cached)in.readObject();if(hit.key.equals(key)){model=hit.model;return hit.metrics;}}catch(IOException|ClassNotFoundException|ClassCastException ignored){/* Rebuild only this keyed model. */}
        Map<String,List<Integer>> groups=new TreeMap<>();for(int i=0;i<data.rows();i++)groups.computeIfAbsent(data.labels().get(i),x->new ArrayList<>()).add(i);
        List<List<Object>> train=new ArrayList<>(),test=new ArrayList<>();List<String> truth=new ArrayList<>();
        for(List<Integer> group:groups.values()){
            if(group.size()<2)throw new IllegalArgumentException("Each risk class needs at least two records for held-out diagnostics");Collections.shuffle(group,new Random(42));int n=Math.max(1,(int)Math.floor(group.size()*.2));
            for(int j=0;j<group.size();j++){int index=group.get(j);if(j<n){List<Object> row=new ArrayList<>(data.training().get(index));row.set(data.predictorCount(),null);test.add(row);truth.add(data.labels().get(index));}else train.add(data.training().get(index));}
        }
        RandomForestModel validation=new RandomForestModel();validation.trainRandomForest(train,data.modelNames(),data.risk());List<String> predicted=validation.predictClass(test);
        if(predicted.size()!=truth.size())throw new IllegalStateException("Invalid held-out prediction count");
        Map<String,Object> metrics=new LinkedHashMap<>();int correct=0;double macro=0;Map<String,Object> perClass=new LinkedHashMap<>();
        for(int i=0;i<truth.size();i++)if(truth.get(i).equals(predicted.get(i)))correct++;
        for(String label:groups.keySet()){int tp=0,fp=0,fn=0;for(int i=0;i<truth.size();i++){boolean t=truth.get(i).equals(label),p=predicted.get(i).equals(label);if(t&&p)tp++;else if(p)fp++;else if(t)fn++;}double f1=2*tp+fp+fn==0?0:2d*tp/(2*tp+fp+fn);macro+=f1;perClass.put(label,Map.of("f1",f1,"true_positives",tp,"false_positives",fp,"false_negatives",fn));}
        metrics.put("method","Weka RandomForest surrogate of existing ecosystem risk labels");metrics.put("cache_key",key);metrics.put("source_sha256",data.hash());metrics.put("seed",RandomForestModel.seed);metrics.put("trees",RandomForestModel.niterations);metrics.put("training_rows_for_diagnostics",train.size());metrics.put("held_out_rows",test.size());metrics.put("held_out_accuracy",(double)correct/truth.size());metrics.put("held_out_macro_f1",macro/groups.size());metrics.put("per_class",perClass);metrics.put("final_fit_rows",data.rows());metrics.put("validation_limit","Stratified random held-out label-reproduction test; not spatial/temporal validation, intervention validation, or independent ecological ground truth. Final model is refit on the complete dataset. In-sample scenario predictions are conditional sensitivity estimates.");
        model=new RandomForestModel();model.trainRandomForest(data.training(),data.modelNames(),data.risk());
        Path temporary=Files.createTempFile(cache,"scenario-model-",".tmp");try{try(ObjectOutputStream out=new ObjectOutputStream(Files.newOutputStream(temporary))){out.writeObject(new Cached(key,model,metrics));}try{Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException ex){Files.move(temporary,path,StandardCopyOption.REPLACE_EXISTING);}}finally{Files.deleteIfExists(temporary);}return metrics;
    }
    @Override public List<String> predict(List<List<Object>> rows)throws Exception{if(model==null)throw new IllegalStateException("Prepare model first");return model.predictClass(rows);}
}
