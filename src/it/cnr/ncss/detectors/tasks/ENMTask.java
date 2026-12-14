package it.cnr.ncss.detectors.tasks;
import java.nio.charset.StandardCharsets;import java.nio.file.*;
import it.cnr.ncss.llm.Llm;

/** Existing entry point, now backed by an audited model-directed ENM tool loop. */
public class ENMTask extends AbstractTask {
    private final ENMAgent agent;private final Path traceDirectory;
    private final ThreadLocal<ENMAgent.Result> lastResult=new ThreadLocal<>();
    public ENMTask(Llm model)throws Exception {
        super(model);answerFile=conf.getProperty("enm_answer");
        agent=new ENMAgent((prompt,schema)->model.sendStructured(prompt,schema,160),prompt->model.sendBoundedText(prompt,1536),()->new LocalMaxEntBackend(conf),14);
        traceDirectory=Path.of(conf.getProperty("cache_folder"),"enm_agent_runs");
    }
    ENMTask(Llm model,ENMAgent agent,Path traces)throws Exception{super(model);this.agent=agent;traceDirectory=traces;}
    public ENMAgent.Result getLastResult(){return lastResult.get();}
    @Override public String handle(String question)throws Exception {
        lastResult.remove();ENMAgent.Result result=agent.run(question);lastResult.set(result);Files.createDirectories(traceDirectory);
        Path target=traceDirectory.resolve(result.requestId()+".json"),temporary=traceDirectory.resolve(result.requestId()+".tmp");Files.writeString(temporary,DataAgent.json(result.trace()),StandardCharsets.UTF_8);
        try{Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(temporary,target,StandardCopyOption.REPLACE_EXISTING);}
        System.out.println("[ENM-AGENT] status="+result.status()+" trace="+target);return result.answer();
    }
    @Override public String generateAnswer(String question){try{return handle(question);}catch(Exception e){return "The ENM request could not be completed or its execution trace saved.";}}
    public static void main(String[] args)throws Exception {System.out.println(new ENMTask(new Llm()).handle(args.length==0?"How reliable is the habitat suitability model for Alcedo atthis?":String.join(" ",args)));}
}
