package it.cnr.ncss.detectors.tasks;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import it.cnr.ncss.llm.Llm;

/** Existing task entry point, now backed by an audited model-directed comparison loop. */
public class RiskComparisonTask extends AbstractTask {
    private final RiskComparisonAgent agent;
    private final Path traceDirectory;
    private final ThreadLocal<RiskComparisonAgent.Result> lastResult=new ThreadLocal<>();
    public RiskComparisonTask(Llm ollama)throws Exception {
        super(ollama);answerFile=conf.getProperty("risk_comparison_answer");
        agent=new RiskComparisonAgent((prompt,schema)->ollama.sendStructured(prompt,schema,192),
            prompt->ollama.sendBoundedText(prompt,1536),this::loadSnapshot,20);
        traceDirectory=Path.of(conf.getProperty("cache_folder"),"risk_comparison_agent_runs");
    }
    RiskComparisonTask(Llm ollama,RiskComparisonAgent agent,Path traces)throws Exception {super(ollama);this.agent=agent;traceDirectory=traces;}
    private RiskComparisonTools loadSnapshot(String question)throws Exception {
        Path path=Path.of(conf.getProperty("knowledge_base_data"));
        return RiskComparisonTools.fromCsv(Files.readAllBytes(path),path.getFileName().toString(),conf.getProperty("longitude_column"),conf.getProperty("latitude_column"),
            conf.getProperty("risk_column"),conf.getProperty("high_risk_label"),conf.getProperty("low_risk_label"),new RandomForestScenarioModel(Path.of(conf.getProperty("cache_folder"))),question);
    }
    public RiskComparisonAgent.Result getLastResult(){return lastResult.get();}
    @Override public String handle(String question)throws Exception {
        lastResult.remove();RiskComparisonAgent.Result result=agent.run(question);lastResult.set(result);Files.createDirectories(traceDirectory);
        Path target=traceDirectory.resolve(result.requestId()+".json"),temporary=traceDirectory.resolve(result.requestId()+".tmp");
        Files.writeString(temporary,DataAgent.json(result.trace()),StandardCharsets.UTF_8);
        try{Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException ex){Files.move(temporary,target,StandardCopyOption.REPLACE_EXISTING);}
        System.out.println("[RISK-COMPARISON-AGENT] status="+result.status()+" trace="+target);return result.answer();
    }
    @Override public String generateAnswer(String question){try{return handle(question);}catch(Exception ex){return "The risk-comparison request could not be completed or its execution trace saved.";}}
    public static void main(String[] args)throws Exception {
        String question=args.length==0?"Compare ecosystem risk when temperature increases by 2°C versus when precipitation decreases by 10%.":String.join(" ",args);
        System.out.println(new RiskComparisonTask(new Llm()).handle(question));
    }
}
