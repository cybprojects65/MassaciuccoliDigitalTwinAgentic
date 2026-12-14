package it.cnr.ncss.detectors.tasks;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.gcube.datanalysis.ecomod.MainTraining;
import it.cnr.ncss.detectors.models.ASCManager;
import it.cnr.ncss.detectors.models.GBIFManager;
import it.cnr.ncss.utils.Config;

/** Existing GBIF/Maxent fitter with input-keyed artifacts, complete output checks and footprint masking. */
public final class LocalMaxEntBackend implements ENMBackend {
    private static final Object FIT_LOCK=new Object();
    private final Config config;
    private final byte[] snapshot;
    private final List<List<String>> records;
    private final Path cache;
    private final String file,sourceHash,threshold,scopeBase;
    private final int lon,lat;
    private final Map<String,Map<String,Object>> features=new LinkedHashMap<>();
    private final Map<String,Integer> indices=new LinkedHashMap<>();
    public LocalMaxEntBackend(Config config)throws Exception {
        this.config=config;Path path=Path.of(config.getProperty("knowledge_base_data"));snapshot=Files.readAllBytes(path);file=path.getFileName().toString();sourceHash=ENMTools.sha(snapshot);
        records=DataTable.parseCsv(new String(snapshot,StandardCharsets.UTF_8).replaceFirst("^\\uFEFF",""));if(records.size()<3)throw new IllegalArgumentException("Expected environmental header, descriptions and records");
        List<String> names=records.getFirst().stream().map(String::strip).toList();if(new HashSet<>(names).size()!=names.size())throw new IllegalArgumentException("Duplicate environmental names");
        for(int r=1;r<records.size();r++)if(records.get(r).size()!=names.size())throw new IllegalArgumentException("Malformed environmental CSV record");
        lon=names.indexOf(config.getProperty("longitude_column"));lat=names.indexOf(config.getProperty("latitude_column"));int risk=names.indexOf(config.getProperty("risk_column"));if(lon<0||lat<0||risk<0)throw new IllegalArgumentException("Configured environmental columns are absent");
        for(int c=0;c<names.size();c++)if(c!=lon&&c!=lat&&c!=risk){
            boolean numeric=true;for(int r=2;r<records.size();r++)try{if(!Double.isFinite(Double.parseDouble(records.get(r).get(c)))){numeric=false;break;}}catch(NumberFormatException e){numeric=false;break;}
            if(numeric){String layer=names.get(c).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+","_").replaceAll("^_|_$","");if(layer.isBlank()||features.containsKey(layer))throw new IllegalArgumentException("Ambiguous predictor raster name");features.put(layer,Map.of("name",names.get(c),"description",records.get(1).get(c)));indices.put(layer,c);}
        }
        if(features.isEmpty())throw new IllegalArgumentException("No complete numeric environmental predictors available");
        cache=Path.of(config.getProperty("cache_folder"),"enm_agent").toAbsolutePath().normalize();Files.createDirectories(cache);threshold=config.getProperty("maxent_threshold_to_use");
        if(!threshold.toLowerCase(Locale.ROOT).contains("logistic threshold"))throw new IllegalArgumentException("This Maxent adapter requires a configured logistic threshold matching the logistic output scale");
        String trainer;Path trainerLocation=Path.of(MainTraining.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if(Files.isRegularFile(trainerLocation))trainer=ENMTools.sha(Files.readAllBytes(trainerLocation));else try(InputStream in=MainTraining.class.getResourceAsStream("MainTraining.class")){if(in==null)throw new IOException("Cannot fingerprint Maxent trainer");trainer=ENMTools.sha(in.readAllBytes());}
        scopeBase="enm-agent-v1|"+sourceHash+"|"+config.getProperty("longitude_column")+"|"+config.getProperty("latitude_column")+"|"+config.getProperty("risk_column")+"|"+config.getProperty("area_polygon")+"|"+config.getProperty("gbif_max_samples")+"|"+threshold+"|prevalence=0.5|"+trainer;
    }
    public Map<String,Object> catalog(){return Map.of("source",file,"source_sha256",sourceHash,"environmental_records",records.size()-2,"predictors",features,"threshold_name",threshold,
        "backend","Existing GBIF occurrence retrieval and bundled Maxent MainTraining fitter; numeric predictors only, excluding coordinates and risk outcome. Input-keyed model artifacts are checked before reuse.",
        "limits","Suitable habitat is a model prediction, not occupancy. Grid connectivity is structural, not demonstrated movement. Training AUC alone is not independent validation. Complete driver outputs are inspected rather than the legacy truncated JSON summary.");}
    public ENMTools load(String species)throws Exception {
        if(!species.matches("[A-Z][a-z]+ [a-z][a-z-]+"))throw new IllegalArgumentException("Provide a canonical scientific binomial");
        String key=ENMTools.sha((scopeBase+"|"+species).getBytes(StandardCharsets.UTF_8));Path root=cache.resolve(key);Files.createDirectories(root);
        synchronized(FIT_LOCK){try(FileChannel channel=FileChannel.open(root.resolve("model.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);var lock=channel.lock()){
            Path manifest=root.resolve("manifest.properties");Properties props=new Properties();
            if(Files.isRegularFile(manifest)){
                try(InputStream in=Files.newInputStream(manifest)){props.load(in);}
                if(valid(root,props,key)){System.out.println("[ENM-BACKEND] Reusing validated Maxent artifacts for "+species);return outputs(root,props,species,true);}
            }
            System.out.println("[ENM-BACKEND] Preparing environmental grids for "+species);
            Path environment=root.resolve("environment");Files.createDirectories(environment);double[] xs=new double[records.size()-2],ys=new double[xs.length];Set<String> seen=new HashSet<>();
            for(int r=2;r<records.size();r++){xs[r-2]=Double.parseDouble(records.get(r).get(lon));ys[r-2]=Double.parseDouble(records.get(r).get(lat));if(!Double.isFinite(xs[r-2])||!Double.isFinite(ys[r-2])||!seen.add(xs[r-2]+":"+ys[r-2]))throw new IllegalArgumentException("Invalid or duplicated environmental cell coordinates");}
            checkAxis(xs);checkAxis(ys); // The reused writer indexes unique coordinates; reject coordinate gaps rather than compress them.
            ASCManager asc=new ASCManager(null);for(var e:indices.entrySet()){double[] values=new double[xs.length];for(int i=0;i<values.length;i++)values[i]=Double.parseDouble(records.get(i+2).get(e.getValue()));asc.toAsc(xs,ys,values,environment.resolve(e.getKey()+".asc").toFile());}
            ENMTools.Raster footprint=ENMTools.Raster.read(environment.resolve(indices.keySet().iterator().next()+".asc"));
            System.out.println("[ENM-BACKEND] Retrieving scoped GBIF occurrences for "+species);
            File downloaded=new GBIFManager().downloadOccurrencesToCsv(species,root.resolve("occurrences").toFile());
            List<List<String>> observations=DataTable.parseCsv(Files.readString(downloaded.toPath()));if(observations.size()<2)throw new IllegalArgumentException("No species occurrences available");
            List<String> header=observations.getFirst();int sci=header.indexOf("species"),xcol=header.indexOf("longitude"),ycol=header.indexOf("latitude");if(sci<0||xcol<0||ycol<0)throw new IllegalArgumentException("Unexpected occurrence CSV columns");
            Path clean=root.resolve("samples.csv");StringBuilder samples=new StringBuilder("species,longitude,latitude\n");Set<String> unique=new HashSet<>();int used=0;
            for(int r=1;r<observations.size();r++){
                List<String> row=observations.get(r);if(row.size()!=header.size()||!row.get(sci).equalsIgnoreCase(species))continue;Double x=ENMTools.number(row.get(xcol)),y=ENMTools.number(row.get(ycol));if(x==null||y==null)continue;
                int c=(int)Math.floor((x-footprint.x)/footprint.cellsize),rr=footprint.rows-1-(int)Math.floor((y-footprint.y)/footprint.cellsize);
                if(c<0||c>=footprint.cols||rr<0||rr>=footprint.rows||!Double.isFinite(footprint.values[rr*footprint.cols+c])||!unique.add(x+":"+y))continue;
                samples.append(species).append(',').append(x).append(',').append(y).append('\n');used++;
            }
            if(used==0)throw new IllegalArgumentException("No unique requested-species occurrences fall inside the environmental footprint");Files.writeString(clean,samples.toString());
            Path generation=Files.createTempDirectory(root,"fit-");boolean complete=false;
            try {
                System.out.println("[ENM-BACKEND] Fitting Maxent for "+species+" from "+used+" unique in-footprint occurrences");
                MainTraining.main(new String[]{clean.toAbsolutePath().toString(),environment.toAbsolutePath().toString(),generation.toAbsolutePath().toString(),"0.5"});
                String stem=species.replace(' ','_');Path result=generation.resolve("maxentResults.csv"),map=generation.resolve(stem+".asc"),mask=generation.resolve("environment_mask.asc");
                if(!Files.isRegularFile(result)||!Files.isRegularFile(map))throw new IOException("Maxent did not produce both results and suitability raster");Files.copy(environment.resolve(indices.keySet().iterator().next()+".asc"),mask,StandardCopyOption.REPLACE_EXISTING);
                props=new Properties();props.setProperty("scope_key",key);props.setProperty("generation",generation.getFileName().toString());props.setProperty("species",species);props.setProperty("created_utc",Instant.now().toString());props.setProperty("gbif_records",String.valueOf(observations.size()-1));props.setProperty("used_occurrences",String.valueOf(used));props.setProperty("occurrences_sha256",ENMTools.sha(Files.readAllBytes(clean)));
                for(String f:List.of("maxentResults.csv",stem+".asc","environment_mask.asc"))props.setProperty("sha:"+f,ENMTools.sha(Files.readAllBytes(generation.resolve(f))));
                ENMTools tools=outputs(root,props,species,false);Path temp=Files.createTempFile(root,"manifest-",".tmp");try(OutputStream out=Files.newOutputStream(temp)){props.store(out,"Validated ENM artifacts");}
                try{Files.move(temp,manifest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(temp,manifest,StandardCopyOption.REPLACE_EXISTING);}complete=true;return tools;
            }finally{if(!complete)try(var files=Files.walk(generation)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        }}
    }
    private static void checkAxis(double[] coordinates){
        double[] sorted=Arrays.stream(coordinates).distinct().sorted().toArray();if(sorted.length<2)throw new IllegalArgumentException("At least two coordinate values are required per grid axis");
        double step=Double.POSITIVE_INFINITY;for(int i=1;i<sorted.length;i++)step=Math.min(step,sorted[i]-sorted[i-1]);
        for(int i=1;i<sorted.length;i++)if(Math.abs((sorted[i]-sorted[i-1])-step)>1e-8*Math.max(1,step))throw new IllegalArgumentException("Environmental grid axes contain gaps/irregular spacing; supply a regular grid before raster export");
    }
    private boolean valid(Path root,Properties p,String key)throws Exception {
        if(!key.equals(p.getProperty("scope_key")))return false;Path generation=root.resolve(p.getProperty("generation","")).normalize();if(!generation.startsWith(root)||generation.equals(root))return false;
        for(String file:List.of("maxentResults.csv",p.getProperty("species","").replace(' ','_')+".asc","environment_mask.asc"))if(!Files.isRegularFile(generation.resolve(file))||!ENMTools.sha(Files.readAllBytes(generation.resolve(file))).equals(p.getProperty("sha:"+file)))return false;return true;
    }
    private ENMTools outputs(Path root,Properties p,String species,boolean reused)throws Exception {
        Path generation=root.resolve(p.getProperty("generation"));ENMTools.Raster distribution=ENMTools.Raster.read(generation.resolve(species.replace(' ','_')+".asc")),mask=ENMTools.Raster.read(generation.resolve("environment_mask.asc"));if(!distribution.aligned(mask))throw new IllegalArgumentException("Maxent output and environmental mask grids are misaligned");
        Map<String,Object> provenance=new LinkedHashMap<>();provenance.put("source",file);provenance.put("source_sha256",sourceHash);provenance.put("scope_key",p.getProperty("scope_key"));provenance.put("created_utc",p.getProperty("created_utc"));provenance.put("reused_validated_artifacts",reused);provenance.put("gbif_records",Integer.parseInt(p.getProperty("gbif_records")));provenance.put("unique_in_footprint_occurrences",Integer.parseInt(p.getProperty("used_occurrences")));provenance.put("occurrences_sha256",p.getProperty("occurrences_sha256"));provenance.put("results_sha256",p.getProperty("sha:maxentResults.csv"));provenance.put("distribution_sha256",p.getProperty("sha:"+species.replace(' ','_')+".asc"));provenance.put("fitter","Bundled MainTraining/Maxent, prevalence setting 0.5; its randomseed setting is retained. The prevalence setting is not a measured occupancy rate. Cached artifacts preserve one realised fit; new fits need not be identical.");
        return new ENMTools(species,Files.readAllBytes(generation.resolve("maxentResults.csv")),distribution,mask.mask(),threshold,features,provenance);
    }
}
