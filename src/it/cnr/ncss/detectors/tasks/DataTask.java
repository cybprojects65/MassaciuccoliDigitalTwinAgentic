package it.cnr.ncss.detectors.tasks;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;

import it.cnr.ncss.llm.Llm;
import it.cnr.ncss.utils.LiveUpdateFile;

/** An agentic DATA task: the LLM chooses data tools and decides when to finish. */
public class DataTask extends AbstractTask {
    private final DataAgent agent;
    private final Path traceDirectory;
    private final ThreadLocal<DataAgent.Result> lastResult = new ThreadLocal<>();

    public DataTask(Llm ollama) throws Exception {
        super(ollama);
        answerFile = conf.getProperty("data_answer"); // Retain the existing task interface/configuration.
        agent = new DataAgent((prompt, schema) -> ollama.sendStructured(prompt, schema, 128),
                prompt -> ollama.sendBoundedText(prompt, 1536), DataTask::loadLiveSnapshot, 8);
        traceDirectory = Path.of("cache", "data_agent_runs");
    }

    // Test seam: the controller and CSV/statistics code remain real; only I/O/models are replaced.
    DataTask(Llm ollama, DataAgent agent, Path traceDirectory) throws Exception {
        super(ollama);
        this.agent = agent;
        this.traceDirectory = traceDirectory;
    }

    private static DataTable loadLiveSnapshot() throws Exception {
        // LiveUpdateFile writes a shared cache file. Capture bytes while holding the same
        // lock for every DATA request, then analyze this immutable snapshot throughout.
        synchronized (LiveUpdateFile.class) {
            Path path = new LiveUpdateFile().getLiveData().toPath();
            return DataTable.fromCsv(Files.readAllBytes(path), path.getFileName().toString(), Instant.now());
        }
    }

    public DataAgent.Result getLastResult() { return lastResult.get(); }

    @Override public String handle(String question) throws Exception {
        lastResult.remove();
        DataAgent.Result result = agent.run(question);
        lastResult.set(result);
        Files.createDirectories(traceDirectory);
        Path target = traceDirectory.resolve(result.requestId() + ".json");
        Path temporary = traceDirectory.resolve(result.requestId() + ".tmp");
        Files.writeString(temporary, DataAgent.json(result.trace()), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
        System.out.println("[DATA-AGENT] status=" + result.status() + " trace=" + target);
        return result.answer();
    }

    /** Run only the DATA agent, without router selection or outer context generation. */
    public static void main(String[] args) throws Exception {
        String question = args.length == 0 ? "Which environmental variables are available in the dataset?"
                : String.join(" ", args);
        DataTask task = new DataTask(new Llm());
        System.out.println(task.handle(question));
        System.out.println("[DATA-AGENT] Final status: " + task.getLastResult().status());
    }

    @Override public String generateAnswer(String question) {
        try { return handle(question); }
        catch (Exception ex) { return "The data request could not be completed or its execution trace saved."; }
    }
}
