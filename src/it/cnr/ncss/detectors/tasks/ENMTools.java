package it.cnr.ncss.detectors.tasks;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Complete Maxent output parsing and structural raster analysis; independent of LLM text. */
public final class ENMTools {
    private final String species,thresholdName;
    private final Map<String,Object> provenance;
    private final Map<String,String> results=new LinkedHashMap<>();
    private final Map<String,Map<String,Object>> features;
    private final Raster raster;
    private final boolean[] mask;
    private final double threshold;
    private final int domain,predicted,suitable;
    private final Map<Integer,Map<String,Object>> spatialCache=new HashMap<>();

    public ENMTools(String species,byte[] csv,Raster raster,boolean[] mask,String thresholdName,
            Map<String,Map<String,Object>> features,Map<String,Object> provenance)throws Exception {
        this.species=species;this.raster=raster;this.mask=mask.clone();this.thresholdName=thresholdName;this.features=new LinkedHashMap<>(features);this.provenance=new LinkedHashMap<>(provenance);
        List<List<String>> rows=DataTable.parseCsv(new String(csv,StandardCharsets.UTF_8).replaceFirst("^\\uFEFF",""));
        if(rows.size()<2)throw new IllegalArgumentException("Maxent results have no fitted-species row");
        List<String> headers=rows.getFirst().stream().map(String::strip).toList();if(new HashSet<>(headers).size()!=headers.size())throw new IllegalArgumentException("Duplicate Maxent result fields");
        int speciesColumn=headers.indexOf("Species");if(speciesColumn<0)throw new IllegalArgumentException("Missing Maxent Species field");
        List<String> selected=null;
        for(int i=1;i<rows.size();i++){
            if(rows.get(i).size()!=headers.size())throw new IllegalArgumentException("Malformed Maxent result row");
            if(rows.get(i).get(speciesColumn).replace('_',' ').equalsIgnoreCase(species)){
                if(selected!=null)throw new IllegalArgumentException("Multiple fitted rows for the species; select one model/replicate explicitly");selected=rows.get(i);
            }
        }
        if(selected==null)throw new IllegalArgumentException("Maxent result row does not match the requested species");
        for(int i=0;i<headers.size();i++)results.put(headers.get(i),selected.get(i).strip());
        Double cut=number(results.get(thresholdName));if(cut==null||cut<0||cut>1)throw new IllegalArgumentException("Missing/invalid configured logistic threshold: "+thresholdName);threshold=cut;
        if(mask.length!=raster.values.length)throw new IllegalArgumentException("Habitat prediction does not align with the environmental footprint");
        int d=0,p=0,s=0;for(int i=0;i<mask.length;i++)if(mask[i]){d++;double v=raster.values[i];if(Double.isNaN(v))continue;if(!Double.isFinite(v)||v<0||v>1)throw new IllegalArgumentException("Expected finite logistic suitability values between zero and one");p++;if(v>=threshold)s++;}
        if(d==0||p==0)throw new IllegalArgumentException("No environmental/predicted cells available for habitat analysis");domain=d;predicted=p;suitable=s;
        // Contributions are model outputs for actual predictor layers, not unrelated CSV columns.
        for(String header:results.keySet())for(String suffix:List.of(" contribution"," permutation importance"))if(header.endsWith(suffix)){
            String layer=header.substring(0,header.length()-suffix.length());if(!features.containsKey(layer))throw new IllegalArgumentException("Unknown environmental layer in Maxent output: "+layer);
        }
    }
    public String species(){return species;}
    public Map<String,Object> model(){Map<String,Object> out=new LinkedHashMap<>();out.put("species",species);out.put("provenance",provenance);out.put("threshold_name",thresholdName);out.put("threshold",threshold);out.put("environmental_cells",domain);out.put("predicted_cells",predicted);out.put("available_outputs",List.of("PERFORMANCE","EXTENT","CONNECTIVITY","DRIVERS"));return out;}
    public Map<String,Object> performance(){
        Map<String,Object> out=new LinkedHashMap<>();out.put("species",species);Map<String,Object> metrics=new LinkedHashMap<>();
        for(var e:results.entrySet())if(e.getKey().toLowerCase(Locale.ROOT).contains("auc")||e.getKey().startsWith("#Training")||e.getKey().startsWith("#Test")||e.getKey().startsWith("#Background"))metrics.put(e.getKey(),number(e.getValue()));
        Double training=number(results.get("Training AUC")),test=number(results.get("Test AUC")),testSamples=number(results.get("#Test samples"));
        for(Double auc:new Double[]{training,test})if(auc!=null&&(auc<0||auc>1))throw new IllegalArgumentException("Invalid AUC outside zero-to-one range");
        out.put("metrics",metrics);out.put("auc_reference_values",Map.of("chance_ranking",0.5,"perfect_ranking",1.0,"minimum",0.0));out.put("training_auc",training);out.put("test_auc",test);out.put("test_sample_count",testSamples);
        out.put("test_auc_supported_by_reported_test_samples",test!=null&&testSamples!=null&&testSamples>0);
        out.put("auc_meaning","AUC describes ranking discrimination of modelled presences against background in this presence-background model. It is not percentage accuracy, calibrated probability, occupancy confirmation or proof of ecological correctness.");
        out.put("reliability_limit",test==null||testSamples!=null&&testSamples<=0?"Only training-fit discrimination is documented here. Independent predictive reliability cannot be established from training AUC alone.":"A test AUC is reported; check the test count and validation design. This output alone does not establish spatial/temporal independence or field validation. A missing test count is not evidence that validation occurred.");
        return out;
    }
    public Map<String,Object> extent(){Map<String,Object> out=new LinkedHashMap<>(model());out.remove("provenance");out.put("suitable_cells",suitable);out.put("unsuitable_predicted_cells",predicted-suitable);out.put("unpredicted_environmental_cells",domain-predicted);out.put("suitable_percent_of_predicted_cells",100d*suitable/predicted);out.put("prediction_coverage_percent_of_environment",100d*predicted/domain);out.put("cellsize_in_coordinate_units",raster.cellsize);out.put("extent_limit","Percentage of mapped environmental cells classified suitable at the configured threshold; not observed occupancy, exact occupied area or a kilometre measure. Missing prediction cells and off-footprint cells are not suitable by assumption.");return out;}
    public Map<String,Object> connectivity(int neighbors){
        if(neighbors!=4&&neighbors!=8)throw new IllegalArgumentException("Choose 4 or 8 grid neighbors");if(spatialCache.containsKey(neighbors))return spatialCache.get(neighbors);
        boolean[] visited=new boolean[mask.length];List<Integer> sizes=new ArrayList<>();int[] queue=new int[mask.length];
        for(int start=0;start<mask.length;start++)if(active(start)&&!visited[start]){
            int head=0,tail=0;queue[tail++]=start;visited[start]=true;
            while(head<tail){int id=queue[head++],r=id/raster.cols,c=id%raster.cols;
                for(int dr=-1;dr<=1;dr++)for(int dc=-1;dc<=1;dc++){
                    if(dr==0&&dc==0||neighbors==4&&Math.abs(dr)+Math.abs(dc)!=1)continue;
                    int nr=r+dr,nc=c+dc;if(nr<0||nr>=raster.rows||nc<0||nc>=raster.cols)continue;
                    int next=nr*raster.cols+nc;if(!visited[next]&&active(next)){visited[next]=true;queue[tail++]=next;}
                }
            }sizes.add(tail);
        }
        sizes.sort(Comparator.reverseOrder());int topThree=sizes.stream().limit(3).mapToInt(Integer::intValue).sum();double median=0;if(!sizes.isEmpty()){int n=sizes.size();median=n%2==1?sizes.get(n/2):(sizes.get(n/2-1)+sizes.get(n/2))/2d;}
        Map<String,Object> out=new LinkedHashMap<>();out.put("species",species);out.put("threshold_name",thresholdName);out.put("threshold",threshold);out.put("neighbors",neighbors);out.put("suitable_cells",suitable);out.put("patch_count",sizes.size());out.put("largest_patch_cells",sizes.isEmpty()?0:sizes.getFirst());
        out.put("largest_patch_percent_of_suitable",suitable==0?null:100d*sizes.getFirst()/suitable);out.put("largest_three_patches_percent_of_suitable",suitable==0?null:100d*topThree/suitable);out.put("mean_patch_cells",sizes.isEmpty()?null:(double)suitable/sizes.size());out.put("median_patch_cells",sizes.isEmpty()?null:median);out.put("single_cell_patches",sizes.stream().filter(n->n==1).count());out.put("largest_patch_sizes_cells",sizes.stream().limit(10).toList());
        out.put("structural_description",suitable==0?"No suitable habitat predicted; connectivity is undefined":sizes.size()==1?"One contiguous suitable grid component":"Multiple structurally disconnected suitable grid components");
        out.put("connectivity_limit","Structural connectivity under the stated grid adjacency and threshold. Diagonal contact counts only with eight neighbors. This is not a dispersal, corridor-permeability or functional-movement model; suitable patches are not confirmed occupied populations. No universal few/many, well-connected or core-area cutoff is imposed.");spatialCache.put(neighbors,out);return out;
    }
    private boolean active(int i){return mask[i]&&Double.isFinite(raster.values[i])&&raster.values[i]>=threshold;}
    public Map<String,Object> drivers(String method){
        String suffix=switch(method){case "CONTRIBUTION"->" contribution";case "PERMUTATION"->" permutation importance";default->throw new IllegalArgumentException("Choose CONTRIBUTION or PERMUTATION");};
        List<Map<String,Object>> ranking=new ArrayList<>();double total=0;int nonzero=0;
        for(var feature:features.entrySet()){
            String key=feature.getKey()+suffix;Double value=number(results.get(key));if(value==null)continue;if(value<0||value>100)throw new IllegalArgumentException("Invalid Maxent driver percentage");
            Map<String,Object> row=new LinkedHashMap<>(feature.getValue());row.put("layer",feature.getKey());row.put("score_percent",value);ranking.add(row);total+=value;if(value>0)nonzero++;
        }
        ranking.sort(Comparator.comparingDouble((Map<String,Object> r)->((Number)r.get("score_percent")).doubleValue()).reversed().thenComparing(r->r.get("layer").toString()));
        double top=ranking.isEmpty()?0:((Number)ranking.getFirst().get("score_percent")).doubleValue();int tied=0;for(var row:ranking)if(Math.abs(((Number)row.get("score_percent")).doubleValue()-top)<1e-9)tied++;
        Map<String,Object> out=new LinkedHashMap<>();out.put("species",species);out.put("method",method);out.put("ranking",ranking);out.put("reported_driver_count",ranking.size());out.put("expected_driver_count",features.size());out.put("missing_driver_scores",features.keySet().stream().filter(k->number(results.get(k+suffix))==null).toList());out.put("sum_reported_percent",total);out.put("positive_score_drivers",nonzero);out.put("top_score_percent",ranking.isEmpty()?null:top);out.put("tied_top_driver_count",ranking.isEmpty()?0:tied);
        boolean complete=ranking.size()==features.size(),normalised=complete&&Math.abs(total-100)<0.1;
        out.put("complete_driver_list",complete);out.put("scores_sum_to_approximately_100",normalised);
        out.put("single_driver_exceeds_half_reported_percent",normalised?top>50:null);
        out.put("equal_reported_scores",normalised&&ranking.stream().allMatch(row->Math.abs(((Number)row.get("score_percent")).doubleValue()-top)<1e-9));
        out.put("interpretation",!complete?"Some predictor scores are missing; a complete driver comparison is unavailable.":total==0?"All available driver scores are zero or absent; no dominant driver can be inferred.":!normalised?"The reported scores do not sum to approximately one hundred percent; a normalized dominance interpretation is unavailable.":top>50?"One driver accounts for more than half of the reported percentage under this method; this is a descriptive majority, not exclusive control.":"No single driver exceeds half under this method. This does not imply equal importance.");
        out.put("driver_limit","Complete available driver list, including zero scores; no cumulative-contribution truncation. Percent contribution is a fitting-path attribution; permutation importance is a different model diagnostic. Correlated predictors can alter both. Neither establishes causal control, response direction, statistical equality or ecological necessity.");return out;
    }
    static Double number(String value){if(value==null||value.isBlank()||value.equalsIgnoreCase("na")||value.equalsIgnoreCase("nan"))return null;try{double d=Double.parseDouble(value);if(!Double.isFinite(d))return null;return d;}catch(NumberFormatException e){return null;}}
    static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}

    /** Strict ESRI ASCII raster, retained as row/column indices to avoid coordinate-rounding merges. */
    public static final class Raster {
        final int rows,cols;final double x,y,cellsize;final double[] values;
        Raster(int rows,int cols,double x,double y,double cellsize,double[] values){this.rows=rows;this.cols=cols;this.x=x;this.y=y;this.cellsize=cellsize;this.values=values;}
        public static Raster read(Path path)throws IOException {
            try(BufferedReader reader=Files.newBufferedReader(path,StandardCharsets.UTF_8)){
                Map<String,Double> h=new HashMap<>();for(int i=0;i<6;i++){String line=reader.readLine();if(line==null)throw new IOException("Incomplete raster header");String[] f=line.strip().split("\\s+");if(f.length!=2||h.putIfAbsent(f[0].toLowerCase(Locale.ROOT),Double.parseDouble(f[1]))!=null)throw new IOException("Invalid raster header");}
                double cd=h.getOrDefault("ncols",0d),rd=h.getOrDefault("nrows",0d),cell=h.getOrDefault("cellsize",0d);if(cd<1||rd<1||cd!=Math.rint(cd)||rd!=Math.rint(rd)||cd*rd>20_000_000||!Double.isFinite(cell)||cell<=0)throw new IOException("Invalid/oversized raster geometry");int cols=(int)cd,rows=(int)rd;
                double x=h.containsKey("xllcorner")?h.get("xllcorner"):h.getOrDefault("xllcenter",Double.NaN)-cell/2,y=h.containsKey("yllcorner")?h.get("yllcorner"):h.getOrDefault("yllcenter",Double.NaN)-cell/2,nodata=h.getOrDefault("nodata_value",-9999d);if(!Double.isFinite(x)||!Double.isFinite(y))throw new IOException("Invalid raster origin");
                double[] values=new double[rows*cols];for(int r=0;r<rows;r++){String line;do{line=reader.readLine();}while(line!=null&&line.isBlank());if(line==null)throw new IOException("Incomplete raster data");String[] fields=line.strip().split("\\s+");if(fields.length!=cols)throw new IOException("Raster row width mismatch");for(int c=0;c<cols;c++){double v=Double.parseDouble(fields[c]);if(!Double.isFinite(v)&&!Double.isNaN(v))throw new IOException("Infinite raster value");values[r*cols+c]=v==nodata?Double.NaN:v;}}
                String extra;while((extra=reader.readLine())!=null)if(!extra.isBlank())throw new IOException("Extra raster data");return new Raster(rows,cols,x,y,cell,values);
            }catch(NumberFormatException e){throw new IOException("Malformed numeric raster value",e);}
        }
        public boolean aligned(Raster other){return rows==other.rows&&cols==other.cols&&Math.abs(cellsize-other.cellsize)<1e-10&&Math.abs(x-other.x)<1e-10&&Math.abs(y-other.y)<1e-10;}
        public boolean[] mask(){boolean[] mask=new boolean[values.length];for(int i=0;i<mask.length;i++)mask[i]=Double.isFinite(values[i]);return mask;}
    }
}
