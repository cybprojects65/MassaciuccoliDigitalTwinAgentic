package it.cnr.ncss.detectors.tasks;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import it.cnr.ncss.detectors.models.RandomForestModel;
import it.cnr.ncss.detectors.tasks.RiskVariationTask.SimulationScenario.ScenarioVariable;
import it.cnr.ncss.llm.KbManager;
import it.cnr.ncss.llm.Llm;
import it.cnr.ncss.utils.StringUtilsDTO;
import it.cnr.ncss.utils.UtilsDTO;

public class RiskVariationTask extends AbstractTask {
    private final RiskVariationAgent agent;
    private final java.nio.file.Path traceDirectory;
    private final ThreadLocal<RiskVariationAgent.Result> lastResult = new ThreadLocal<>();
    public RiskVariationAgent.Result getLastResult() { return lastResult.get(); }
    private ScenarioEngine loadScenario(String question) throws Exception {
        java.nio.file.Path path = java.nio.file.Path.of(conf.getProperty("knowledge_base_data"));
        ScenarioData data = ScenarioData.fromCsv(java.nio.file.Files.readAllBytes(path), path.getFileName().toString(),
            conf.getProperty("longitude_column"), conf.getProperty("latitude_column"), conf.getProperty("risk_column"), conf.getProperty("high_risk_label"));
        return new ScenarioEngine(data, new RandomForestScenarioModel(java.nio.file.Path.of(conf.getProperty("cache_folder"))), question);
    }
    RiskVariationTask(Llm ollama, RiskVariationAgent agent, java.nio.file.Path traces) throws Exception {
        super(ollama); this.agent = agent; this.traceDirectory = traces;
    }


	public RiskVariationTask(Llm ollama) throws Exception {
		super(ollama);
		answerFile = conf.getProperty("risk_variation_answer");
        agent = new RiskVariationAgent((prompt, schema) -> ollama.sendStructured(prompt, schema, 192),
            prompt -> ollama.sendBoundedText(prompt, 1536), this::loadScenario, 16);
        traceDirectory = java.nio.file.Path.of(conf.getProperty("cache_folder"), "risk_variation_agent_runs");
	}

	public String information_extraction_json;
	SimulationResultReport report;
	SimplifiedSimulationResultReport simpleReport;
	private String raw;

	/** Legacy compatibility for RiskComparisonTask only. Its comparison workflow is not migrated by this patch. */
    @Deprecated
    public SimplifiedSimulationResultReport projectRiskVariation(SimulationScenario simulation) throws Exception{

		String risk_column = conf.getProperty("risk_column");

		String high_risk_label = conf.getProperty("high_risk_label");

		KbManager kb = new KbManager();
		

		// read the result
		List<ScenarioVariable> variables = simulation.scenario;
		List<List<Object>> reanalysedMatrix = kb.getFeatureMatrix();

		for (ScenarioVariable variable : variables) {

			System.out.println("[RISK VARIATION] variable: " + variable.variable);
			System.out.println("[RISK VARIATION] variation: " + variable.change.value);
			System.out.println("[RISK VARIATION] variation units: " + variable.change.unit);
			String variableNameNorm = llm.normalizeFeatureName(variable.variable);
			System.out.println("[RISK VARIATION] normalised variable: " + variableNameNorm);
			boolean ispercentage = false;
			Double variation = 0d;
			if (variable.change != null) {
				ispercentage = (variable.change.unit.contains("percent") || variable.change.unit.contains("fraction"));
				variation = Double.parseDouble(variable.change.value.replace("+", "").replace("%", ""));
			}

			String s = variable.original_expression.toLowerCase();

			boolean increase = s.matches(
					".*\\b(increase|increases|increased|increasing|rise|rises|rising|grow|grows|growing|higher|more|greater|gain|gains|improve|improves)\\b.*");

			boolean decrease = s.matches(
					".*\\b(decrease|decreases|decreased|decreasing|decline|declines|declining|reduce|reduces|reduced|reducing|lower|less|loss|losses|drop|drops|fall|falls|falling|cooler|colder)\\b.*");

			if (increase && !decrease && variation < 0) {
				variation = Math.abs(variation);
			}

			if (decrease && !increase && variation > 0) {
				variation = -Math.abs(variation);
			}

			if (ispercentage) {
				if (Math.abs(variation)> 1)
					variation = variation / 100;
			}

			if (variableNameNorm.toLowerCase().contains("loss") || variableNameNorm.toLowerCase().contains("decrease"))
				variation = -1 * variation;
			
			variable.variable_normalised = variableNameNorm;
			
			System.out.println("[RISK VARIATION] normalised variation: " + variation);

			variable.change.actual_change = variation;
			variable.change.ispercentage=ispercentage;
			reanalysedMatrix = kb.reanalysis(reanalysedMatrix, variableNameNorm, variation, ispercentage);

		}

		String cached_model = new File(conf.getProperty("cache_folder"), "risk_variation_rf.bin").getAbsolutePath();
		RandomForestModel rf = null;
		System.out.println("[RISK VARIATION] checking RF in the cache");
		try {
			ObjectInputStream ooi = new ObjectInputStream(new FileInputStream(cached_model));
			rf = (RandomForestModel) ooi.readObject();
			ooi.close();

		} catch (Exception e) {
			System.out.println("[RISK VARIATION] cached model not available");
		}

		List<List<Object>> matrix = kb.getFeatureMatrix();

		if (rf == null) {

			System.out.println("[RISK VARIATION] training baseline RF");
			rf = new RandomForestModel();
			rf.trainRandomForest(matrix, kb.getFeatures(), risk_column);
			System.out.println("[RISK VARIATION] caching the model");
			ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(cached_model));
			oos.writeObject(rf);
			oos.close();

		}

		// Instances dataset = rf.getTrainingSet();
		// List<double[]> testPreditions = rf.predict(reanalysedMatrix);
		// List<double[]> baselinePredictions = rf.predictProbabilityTrainingSet();

		System.out.println("[RISK VARIATION] predicting the simulated dataset");

		List<String> testPreditions = rf.predictClass(reanalysedMatrix);
		/*
		 * int i=0; for (String tp:testPreditions) { if (tp.equals(high_risk_label))
		 * System.out.println("--- "+i+" ...."); i++; }
		 */

		System.out.println("[RISK VARIATION] predicting the baseline training set");
		List<String> baselinePredictions = rf.predictClass(matrix);

		double relativeVar = rf.outputRelativeVariation(baselinePredictions, testPreditions, high_risk_label);

		relativeVar = UtilsDTO.toPercentage(relativeVar);

		System.out.println("[RISK VARIATION] relative variation of risk: " + relativeVar + "%");

		SimplifiedSimulationResultReport simpleReport = new SimplifiedSimulationResultReport();

		double relative_change_rounded = UtilsDTO.roundToDigits(relativeVar, 3);
		if (relative_change_rounded>0d)
			simpleReport.risk_change = "+"+relative_change_rounded + "%";
		else if (relative_change_rounded<0d)
			simpleReport.risk_change = relative_change_rounded + "%";
		else
			simpleReport.risk_change = "0";
		
		
		simpleReport.interpretation = "";

		for (ScenarioVariable v : variables) {
			if (v.original_expression != null && v.original_expression.trim().length() > 0) {
				double changeofv = v.change.actual_change;
				String changeofvS = ""+changeofv;
				if (changeofv>0.0001)
					changeofvS="+"+changeofv;
				else if (changeofv<0.0001)
					changeofvS=""+changeofv;
				if (v.change.ispercentage)
					simpleReport.interpretation += v.variable_normalised + " (applied relative change: "+changeofvS+")"+"; ";
				else
					simpleReport.interpretation += v.variable_normalised + " (applied absolute change: "+changeofvS+")"+"; ";
			}
		}
		System.out.println("[RISK VARIATION] report:\n " + simpleReport.toJson());
		
		return simpleReport;
	}
	
    /** Main user-request path: model-directed scenario tools, not the legacy extraction prompt. */
    @Override public String handle(String question) throws Exception {
        lastResult.remove(); RiskVariationAgent.Result result = agent.run(question); lastResult.set(result);
        java.nio.file.Files.createDirectories(traceDirectory);
        java.nio.file.Path target = traceDirectory.resolve(result.requestId() + ".json");
        java.nio.file.Path temporary = traceDirectory.resolve(result.requestId() + ".tmp");
        java.nio.file.Files.writeString(temporary, DataAgent.json(result.trace()), java.nio.charset.StandardCharsets.UTF_8);
        try { java.nio.file.Files.move(temporary, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        catch (java.nio.file.AtomicMoveNotSupportedException ex) { java.nio.file.Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        System.out.println("[RISK-VARIATION-AGENT] status=" + result.status() + " trace=" + target);
        return result.answer();
    }
    @Override public String generateAnswer(String question) {
        try { return handle(question); }
        catch (Exception ex) { return "The risk-variation request could not be completed or its execution trace saved."; }
    }
    public static void main(String[] args) throws Exception {
        RiskVariationTask task = new RiskVariationTask(new Llm());
        if (args.length == 2 && args[0].equals("--batch")) {
            List<java.util.Map<String,Object>> results = new ArrayList<>();
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of(args[1]))) {
                String question = line.strip(); if (question.isEmpty()) continue;
                String answer = task.handle(question); RiskVariationAgent.Result result = task.getLastResult();
                results.add(java.util.Map.of("question", question, "answer", answer, "status", result.status(), "request_id", result.requestId()));
                System.out.println("QUESTION: " + question + "\nANSWER: " + answer);
            }
            java.nio.file.Path folder = task.traceDirectory.resolveSibling("risk_variation_agent_batches"); java.nio.file.Files.createDirectories(folder);
            java.nio.file.Path report = folder.resolve(UUID.randomUUID() + ".json");
            java.nio.file.Files.writeString(report, DataAgent.json(results));
            System.out.println("[RISK-VARIATION-AGENT] Batch report: " + report);
        } else System.out.println(task.handle(args.length == 0 ? "What is the ecosystem risk if tree cover increases by 70% across the basin?" : String.join(" ", args)));
    }

	public static String formatInterpretationSummary(SimplifiedSimulationResultReport simpleReport) {

		String request_interpretation = simpleReport.interpretation;
		String risk_change = simpleReport.risk_change;

		StringBuffer sb = new StringBuffer();

		sb.append("Interpretation of the scenario: " + request_interpretation + "\n");
		sb.append("Estimated variation in the ecosystem risk: " + risk_change + "\n");

		return sb.toString();

	}

	public String buildPrompt(String query, List<String> docs, String promptFile) throws Exception {
		String context = "";
		if (docs != null) {
			context = String.join("\n\n", docs.stream().toList());
		}

		String promptText = StringUtilsDTO.getText(new File(answerFile));
		String uuid = "" + UUID.randomUUID();
		java.nio.file.Files.writeString(java.nio.file.Path.of("./prompt_testing/prompt_template_" + uuid + ".txt"),
				promptText);

		promptText = promptText.replace("{{USER_REQUEST}}", query);
		promptText = promptText.replace("{{VARIATION}}", raw);
		promptText = promptText.replace("CONTEXTUAL_INFORMATION", context);

		// System.out.println("[CORRELATION] prompt:\n"+promptText);
		java.nio.file.Files.writeString(java.nio.file.Path.of("./prompt_testing/prompt_" + uuid + ".txt"), promptText);

		String prompt = """
				%s
				""".formatted(promptText);

		return prompt;
	}

	/*
	 * @Override public String buildPrompt(String query, List<String> docs, String
	 * promptFile) throws Exception {
	 * 
	 * String context = ""; if (docs != null) { context = String.join("\n\n",
	 * docs.stream().toList()); }
	 * 
	 * String promptText = StringUtilsDTO.getText(new File(answerFile));
	 * 
	 * String uuid = ""+UUID.randomUUID();
	 * java.nio.file.Files.writeString(java.nio.file.Path.of(
	 * "./prompt_testing/prompt_template_"+uuid+".txt"),promptText);
	 * 
	 * //String knowledgejson = report.toJson(); String knowledgejson =
	 * simpleReport.toJson();
	 * 
	 * 
	 * promptText = promptText.replace("{{KNOWLEDGE}}", knowledgejson); promptText =
	 * promptText.replace("{{USER_REQUEST}}", query); promptText =
	 * promptText.replace("{{CONTEXT}}", context);
	 * 
	 * java.nio.file.Files.writeString(java.nio.file.Path.of(
	 * "./prompt_testing/prompt_"+uuid+".txt"),promptText); String prompt = """ %s
	 * """.formatted(promptText);
	 * 
	 * //System.out.println("[RISK VARIATION] prompt:\n" + prompt); return prompt; }
	 */
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class SimulationScenario {

		public String target;
		public List<ScenarioVariable> scenario;

		@JsonIgnoreProperties(ignoreUnknown = true)
		public static class ScenarioVariable {

			public String variable;
			
			public String variable_normalised;

			public String original_expression;

			public String interpretation;

			public Double confidence;

			public Change change;
			
			

			@Override
			public String toString() {
				return variable + " -> " + change;
			}
		}

		@JsonIgnoreProperties(ignoreUnknown = true)
		public static class Change {

			public String value;

			public String unit;

			public double actual_change;
			
			public boolean ispercentage;
			
			@Override
			public String toString() {
				return value + " " + unit;
			}
		}

		/**
		 * Parse the JSON produced by Llama.
		 */
		public static SimulationScenario fromJson(String json) throws Exception {

			ObjectMapper mapper = new ObjectMapper();

			mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

			return mapper.readValue(json, SimulationScenario.class);
		}

		@Override
		public String toString() {

			StringBuilder sb = new StringBuilder();

			sb.append("Target: ").append(target).append("\n");

			if (scenario != null) {
				for (ScenarioVariable v : scenario) {
					sb.append(v.variable).append(" = ").append(v.change.value).append(" ").append(v.change.unit)
							.append("\n");
				}
			}

			return sb.toString();
		}
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class SimplifiedSimulationResultReport {

		public String interpretation;
		public String risk_change;

		public String toJson() throws Exception {
			ObjectMapper mapper = new ObjectMapper();
			mapper.enable(SerializationFeature.INDENT_OUTPUT);
			return mapper.writeValueAsString(this);
		}
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public class SimulationResultReport {

		public String user_question;
		public String target;
		public RiskChange risk_change;
		public List<Contributor> main_contributors_to_high_risk_increase = new ArrayList<>();

		@JsonIgnoreProperties(ignoreUnknown = true)
		public static class RiskChange {
			public String type;
			public double value;
			public String unit;

			public RiskChange() {
			}

			public RiskChange(String type, double value, String unit) {
				this.type = type;
				this.value = value;
				this.unit = unit;
			}
		}

		@JsonIgnoreProperties(ignoreUnknown = true)
		public static class Contributor {
			public String variable;
			public String display_name;
			public String value;
			public String unit;
			public String interpretation;

			public Contributor() {
			}

			public Contributor(String variable, String displayName, String value, String unit, String interpretation) {
				this.variable = variable;
				this.display_name = displayName;
				this.value = value;
				this.unit = unit;
				this.interpretation = interpretation;
			}
		}

		public SimulationResultReport() {
		}

		public SimulationResultReport(String userQuestion, String target, RiskChange riskChange) {
			this.user_question = userQuestion;
			this.target = target;
			this.risk_change = riskChange;
		}

		public void addContributor(String variable, String displayName, String value, String unit,
				String interpretation) {
			main_contributors_to_high_risk_increase
					.add(new Contributor(variable, displayName, value, unit, interpretation));
		}

		public String toJson() throws Exception {
			ObjectMapper mapper = new ObjectMapper();
			mapper.enable(SerializationFeature.INDENT_OUTPUT);
			return mapper.writeValueAsString(this);
		}

		public static SimulationResultReport fromJson(String json) throws Exception {
			ObjectMapper mapper = new ObjectMapper();
			return mapper.readValue(json, SimulationResultReport.class);
		}
	}

}
