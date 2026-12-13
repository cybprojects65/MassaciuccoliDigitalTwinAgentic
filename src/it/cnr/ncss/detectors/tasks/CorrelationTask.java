package it.cnr.ncss.detectors.tasks;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import it.cnr.ncss.llm.Llm;

/** Model-directed orchestration of the existing association statistics. */
public class CorrelationTask extends AbstractTask {
    private final CorrelationAgent agent;
    private final Path traceDirectory;
    private final ThreadLocal<CorrelationAgent.Result> lastResult = new ThreadLocal<>();
    public CorrelationTask(Llm ollama) throws Exception {
        super(ollama);
        answerFile = conf.getProperty("correlation_answer"); similarity = 0.5;
        agent = new CorrelationAgent((prompt, schema) -> ollama.sendStructured(prompt, schema, 128),
                prompt -> ollama.sendBoundedText(prompt, 1536), this::loadSnapshot, 10);
        traceDirectory = Path.of("cache", "correlation_agent_runs");
    }
    CorrelationTask(Llm ollama, CorrelationAgent agent, Path traces) throws Exception {
        super(ollama); this.agent = agent; traceDirectory = traces;
    }
    private CorrelationTools loadSnapshot() throws Exception {
        Path path = Path.of(conf.getProperty("knowledge_base_data"));
        return CorrelationTools.fromCsv(Files.readAllBytes(path), path.getFileName().toString(),
                conf.getProperty("longitude_column"), conf.getProperty("latitude_column"), conf.getProperty("risk_column"));
    }
    public CorrelationAgent.Result getLastResult() { return lastResult.get(); }
    @Override public String handle(String question) throws Exception {
        lastResult.remove(); CorrelationAgent.Result result = agent.run(question); lastResult.set(result);
        Files.createDirectories(traceDirectory);
        Path target = traceDirectory.resolve(result.requestId() + ".json");
        Path temporary = traceDirectory.resolve(result.requestId() + ".tmp");
        Files.writeString(temporary, DataAgent.json(result.trace()), StandardCharsets.UTF_8);
        try { Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException ex) { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING); }
        System.out.println("[CORRELATION-AGENT] status=" + result.status() + " trace=" + target);
        return result.answer();
    }
    @Override public String generateAnswer(String question) {
        try { return handle(question); }
        catch (Exception ex) { return "The correlation request could not be completed or its execution trace saved."; }
    }
    /** Run this task directly; --batch tests/correlation_queries.txt exercises the supplied query set. */
    public static void main(String[] args) throws Exception {
        CorrelationTask task = new CorrelationTask(new Llm());
        if (args.length == 2 && args[0].equals("--batch")) {
            List<Map<String,Object>> results = new ArrayList<>();
            for (String line : Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8)) {
                String question = line.strip(); if (question.isEmpty()) continue;
                String answer = task.handle(question); CorrelationAgent.Result result = task.getLastResult();
                results.add(Map.of("question", question, "answer", answer, "status", result.status(), "request_id", result.requestId()));
                System.out.println("QUESTION: " + question + "\nANSWER: " + answer);
            }
            Path folder = Path.of("cache", "correlation_agent_batches"); Files.createDirectories(folder);
            Path report = folder.resolve(UUID.randomUUID() + ".json");
            Files.writeString(report, DataAgent.json(results), StandardCharsets.UTF_8);
            System.out.println("[CORRELATION-AGENT] Batch report: " + report);
        } else {
            String question = args.length == 0 ? "Which environmental variables are most strongly associated with biodiversity in the Massaciuccoli basin?" : String.join(" ", args);
            System.out.println(task.handle(question));
        }
    }
}
