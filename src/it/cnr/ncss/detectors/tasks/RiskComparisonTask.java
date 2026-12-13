package it.cnr.ncss.detectors.tasks;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import it.cnr.ncss.detectors.tasks.RiskComparisonTask.ComparisonScenario.ScenarioVariable;
import it.cnr.ncss.detectors.tasks.RiskVariationTask.SimplifiedSimulationResultReport;
import it.cnr.ncss.detectors.tasks.RiskVariationTask.SimulationScenario;
import it.cnr.ncss.llm.KbManager;
import it.cnr.ncss.llm.Llm;
import it.cnr.ncss.utils.StringUtilsDTO;
import it.cnr.ncss.utils.UtilsDTO;

public class RiskComparisonTask extends AbstractTask  {

	public RiskComparisonTask(Llm ollama) throws Exception {
		super(ollama);
		answerFile = conf.getProperty("risk_comparison_answer");
	}

	public String information_extraction_json;
	
	public SimplifiedSimulationResultReport reportA;
	public SimplifiedSimulationResultReport reportB;
	private String raw;
	
	public List<List<Object>> buildScenarioMatrix(List<ScenarioVariable> variables, List<List<Object>> baseline)
			throws Exception {
		if (variables == null) {
			System.out.println("[RISK COMPARISON] variable information is not available");
			return baseline;
		}

		KbManager kb = new KbManager();
		List<List<Object>> reanalysedMatrix = UtilsDTO.deepCopy(baseline);

		for (ScenarioVariable variable : variables) {
			String variableName = "";
			double value = 0;
			String unit = "";
			String originalExpression = "";

			if (variable.variable != null) {
				variableName = variable.variable;
				value = variable.change.value;
				unit = variable.change.unit;
				originalExpression = variable.original_expression;
			}

			System.out.println("[RISK COMPARISON] variable: " + variableName);
			System.out.println("[RISK COMPARISON] value: " + value);
			System.out.println("[RISK COMPARISON] unit: " + unit);

			String variableNameNorm = llm.normalizeFeatureName(variableName);

			System.out.println("[RISK COMPARISON] normalised variable: " + variableNameNorm);

			boolean ispercentage = (unit.contains("percent") || unit.contains("fraction"));

			String s = originalExpression.toLowerCase();

			boolean increase = s.matches(
					".*\\b(increase|increases|increased|increasing|rise|rises|rising|grow|grows|growing|higher|more|greater|gain|gains|improve|improves)\\b.*");

			boolean decrease = s.matches(
					".*\\b(decrease|decreases|decreased|decreasing|decline|declines|declining|reduce|reduces|reduced|reducing|lower|less|loss|losses|drop|drops|fall|falls|falling|cooler|colder)\\b.*");

			if (increase && !decrease && value < 0) {
				value = Math.abs(value);
			}

			if (decrease && !increase && value > 0) {
				value = -Math.abs(value);
			}

			if (ispercentage) {
				if (value > 1)
					value = value / 100;
			}

			reanalysedMatrix = kb.reanalysis(reanalysedMatrix, variableNameNorm, value, ispercentage);

		}

		return reanalysedMatrix;

	}

	@Override
	public String handle(String question) throws Exception {

		System.out.println("[RISK COMPARISON] informationRetrieval through LLM");

		information_extraction_json = llm.sendRequestWithJsonOutputString(question,
				this.conf.getProperty("risk_comparison_extraction_prompt"));

		ObjectMapper mapper = new ObjectMapper();
		ComparisonScenario simulation = (ComparisonScenario) mapper.readValue(information_extraction_json,
				ComparisonScenario.class);


		// read the result
		System.out.println("[RISK COMPARISON] processing scenario A");
		List<ScenarioVariable> variablesA = simulation.scenario_a;
		SimulationScenario simulationA = toRiskVariationScenario(variablesA);
		RiskVariationTask variationA = new RiskVariationTask(this.llm);
		reportA = variationA.projectRiskVariation(simulationA);
		
		
		System.out.println("\n[RISK COMPARISON] processing scenario B");
		List<ScenarioVariable> variablesB = simulation.scenario_b;
		SimulationScenario simulationB = toRiskVariationScenario(variablesB);
		RiskVariationTask variationB = new RiskVariationTask(this.llm);
		reportB = variationB.projectRiskVariation(simulationB);
		
		String answer = generateAnswer(question);
		return answer;
	}
	
	@Override
	public String generateAnswer(String query) {

		System.out.println("\n[RISK COMPARISON] ANSWER QUERY START");

		try {
			raw = "";
			String rawA = "";
			String rawB = "";
			
			if (reportA == null && reportB==null) {
				raw = "";
				return raw;
			} else {
				if (reportA != null) {
			
					rawA += RiskVariationTask.formatInterpretationSummary(reportA);
					System.out.println("\n[RISK COMPARISON] RAW ANSWER FOR SCENARIO A: \n" + rawA);
					raw+="**Scenario A**:\n"+rawA;
				} if  (reportB!=null){
				
					rawB += RiskVariationTask.formatInterpretationSummary(reportB);
					System.out.println("\n[RISK COMPARISON] RAW ANSWER FOR SCENARIO B: \n" + rawB);
					raw+="\n**Scenario B**:\n"+rawB;
				}
				
				String answer = super.generateAnswer(query);

				answer += "\n\n**Technical details**\n\n" + raw;
				return answer.trim();
			}
			
		} catch (Exception e) {
			System.out.println("[RISK COMPARISON ERROR] " + e.getMessage());
			return "An error occurred while generating the answer for risk variation request.";
		}
	}

	private SimulationScenario toRiskVariationScenario(List<ScenarioVariable> variablesA) throws Exception{

		SimulationScenario simulationA  = new SimulationScenario();
		
		simulationA.scenario = new ArrayList<RiskVariationTask.SimulationScenario.ScenarioVariable>();
		
		for (ScenarioVariable variable : variablesA) {
			
			it.cnr.ncss.detectors.tasks.RiskVariationTask.SimulationScenario.ScenarioVariable variableVariation = new it.cnr.ncss.detectors.tasks.RiskVariationTask.SimulationScenario.ScenarioVariable();
			variableVariation.variable = variable.variable;
			variableVariation.original_expression = variable.original_expression;
			variableVariation.change = new it.cnr.ncss.detectors.tasks.RiskVariationTask.SimulationScenario.Change();
			
			variableVariation.change.value = ""+variable.change.value;
			variableVariation.change.unit = variable.change.unit;
			
			simulationA.scenario.add(variableVariation);
			
		}
		
		
		
		return simulationA;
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
		promptText = promptText.replace("{{COMPARISON}}", raw);
		promptText = promptText.replace("CONTEXTUAL_INFORMATION", context);

		// System.out.println("[CORRELATION] prompt:\n"+promptText);
		java.nio.file.Files.writeString(java.nio.file.Path.of("./prompt_testing/prompt_" + uuid + ".txt"), promptText);

		String prompt = """
				%s
				""".formatted(promptText);

		return prompt;
	}


	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class ComparisonScenario {

		public String target;
		public boolean comparison;

		public List<ScenarioVariable> scenario_a = new ArrayList<>();
		public List<ScenarioVariable> scenario_b = new ArrayList<>();

		@JsonIgnoreProperties(ignoreUnknown = true)
		public static class ScenarioVariable {
			public String variable;
			public String original_expression;
			public String interpretation;
			public Change change;

			@Override
			public String toString() {
				return variable + " = " + change;
			}
		}

		@JsonIgnoreProperties(ignoreUnknown = true)
		public static class Change {
			public double value;
			public String unit;

			@Override
			public String toString() {
				return value + " " + unit;
			}
		}

		public static ComparisonScenario fromJson(String json) throws Exception {
			ObjectMapper mapper = new ObjectMapper();
			mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
			return mapper.readValue(json, ComparisonScenario.class);
		}

		public boolean hasScenarioA() {
			return scenario_a != null && !scenario_a.isEmpty();
		}

		public boolean hasScenarioB() {
			return scenario_b != null && !scenario_b.isEmpty();
		}

		@Override
		public String toString() {
			StringBuilder sb = new StringBuilder();

			sb.append("Target: ").append(target).append("\n");
			sb.append("Comparison: ").append(comparison).append("\n");

			sb.append("Scenario A:\n");
			if (scenario_a != null) {
				for (ScenarioVariable v : scenario_a) {
					sb.append("  ").append(v).append("\n");
				}
			}

			sb.append("Scenario B:\n");
			if (scenario_b != null) {
				for (ScenarioVariable v : scenario_b) {
					sb.append("  ").append(v).append("\n");
				}
			}

			return sb.toString();
		}
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public class SimulationResultReport {

		public String user_question;
		public String target;
		public RiskChange risk_change_in_scenario_A;
		public RiskChange risk_change_in_scenario_B;
		public List<Contributor> main_contributors_to_high_risk_increase_in_scenario_A = new ArrayList<>();
		public List<Contributor> main_contributors_to_high_risk_increase_in_scenario_B = new ArrayList<>();

		@JsonIgnoreProperties(ignoreUnknown = true)
		public static class RiskChange {
			public String type;
			public double value;
			public String unit;
			public String scenario_summary;

			public RiskChange() {
			}

			public RiskChange(String type, double value, String unit, String scenario_summary) {
				this.type = type;
				this.value = value;
				this.unit = unit;
				this.scenario_summary = scenario_summary;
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

		public SimulationResultReport(String userQuestion, String target, RiskChange riskChangeA,
				RiskChange riskChangeB) {
			this.user_question = userQuestion;
			this.target = target;
			this.risk_change_in_scenario_A = riskChangeA;
			this.risk_change_in_scenario_B = riskChangeB;
		}

		public void addContributor(String variable, String displayName, String value, String unit,
				String interpretation, String scenario) {
			if (scenario == "A")
				main_contributors_to_high_risk_increase_in_scenario_A
						.add(new Contributor(variable, displayName, value, unit, interpretation));
			else
				main_contributors_to_high_risk_increase_in_scenario_B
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