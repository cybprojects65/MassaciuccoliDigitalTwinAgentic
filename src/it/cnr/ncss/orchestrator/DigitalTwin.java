package it.cnr.ncss.orchestrator;

import it.cnr.ncss.detectors.tasks.AbstractTask;
import it.cnr.ncss.detectors.tasks.ChatTask;
import it.cnr.ncss.llm.Llm;
import it.cnr.ncss.utils.StringUtilsDTO;

public class DigitalTwin {

	public DigitalTwin() throws Exception {

		llm = new Llm();
		rout = new Router(llm);

	}

	public Llm llm;
	public Router rout;

	public String manageRequest(String query) throws Exception {

		System.out.println("[MAIN] User's query: " + query);

		long t0 = System.currentTimeMillis();

		String queryNorm = StringUtilsDTO.normalizeQuery(query);

		// QueryIntent route = rout.route(queryNorm);
		Intents route = rout.lightroute(queryNorm);

		long t01 = System.currentTimeMillis();

		// System.out.println("[MAIN] Routed: " + QueryIntent.valueOf(route.name()) + "
		// in " + (t01 - t0) + "ms");
		System.out.println("[MAIN] Routed: " + Intents.valueOf(route.name()) + " in " + (t01 - t0) + "ms");

		String answer = "";
		AbstractTask task = rout.getTask();
		try {
			answer = task.handle(query);
			if (answer.trim().startsWith(AbstractTask.REFORMULATE_ANSWER)) {
				System.out.println("[MAIN] THE SYSTEM WAS UNABLE TO MANAGE THE REQUEST, LET'S TRY WITH ANOTHER TASK");
				throw new Exception("could not manage the question");
			}
			if (!(task instanceof ChatTask)) {
				task = new ChatTask(llm);

				String contextualInformation = task.summariseKBAnswer(query);
				if (contextualInformation != null && contextualInformation.length() > 0)
					answer = answer + "\n\n**Ecological context**\n\n" + contextualInformation;
				else {
					System.out.println("[MAIN] No contextual information is available for the user query");
				}
				
				System.out.println("[MAIN] \n-------------\n Raw answer: \n"+answer+"\n-------------\n");
				
				if (task.produce_tech_report) {
					System.out.println("[MAIN] producing techrep");
					answer = task.produceTechnicalReport(answer);
				}
			}
		} catch (Exception e) {
			e.printStackTrace();
			System.out.println("[MAIN] ERROR WHILE HANDLING REQUEST - FALLBACK TO GENERAL CHAT");
			task = new ChatTask(llm);
			answer = task.handle(query);
		}
		long t1 = System.currentTimeMillis();
		System.out.println("[MAIN] Request processed in (" + (t1 - t0) + " ms)");
		// System.out.println("\nINTERPRETATION:");
		// System.out.println(answer);
		// System.out.println("\n---------------------------");
		return answer;

	}

	public static void main(String[] args) throws Exception {

		// String query = "what impacts biodiversity most?";
		// String query = "hello man!";
		// String query = "show me the latest data";
//		String query = "Which aspects of ecosystem functioning are represented in the dataset?";
		// String query = "Which ecological variables are available in the dataset for
		// ecosystem assessment?";
		// String query = "Which environmental variables contribute most to ecosystem
		// risk under changing climatic conditions?";
		// String query = "Which climate-related variable has the strongest impact on
		// ecosystem risk?";
		// String query = "What is the ecosystem risk if temperature increases by 3°C
		// but tree cover also increases significantly?";
		// String query = "What happens to ecosystem risk when tree cover increases from
		// 30% to 70%?";
		// String query = "What happens to ecosystem risk when tree cover increases of
		// 30%?";
		// String query = "Compare increased temperature and reduced tree cover in terms
		// of ecosystem risk";
		// String query = "Which has a stronger effect on ecosystem risk:
		// evapotranspiration increase or precipitation decrease?";
		// String query = "give me the latest data";

		// String query = "Which environmental variables are available in the dataset?";
		// String query = "give me the latest data on temperature";

		// String query = "Assess ecosystem risk under a scenario with increased
		// temperature and reduced precipitation.";
		// String query = "Assess ecosystem risk under a scenario with temperature
		// increase by 1%";
		//
		// String query = "give me the latest data on precipitation";
		// String query = "which are the latest data on tree cover that you host?";

		// String query = "Which environmental variables are most strongly associated
		// with biodiversity patterns in the Massaciuccoli basin?";
		// String query = "How could increasing temperature affect the Massaciuccoli
		// lake ecosystem?";

		// String query = "which factors increase temperature?";
		// String query = "which factors have no effect on temperature?";
		// String query = "Does tree cover alone control biodiversity?";
		// String query = "How does biodiversity influence ecosystem risk in the
		// Massaciuccoli basin?";

		// String query = "Compare a scenario with increased tree cover (70%) and one
		// with reduced biodiversity (−30%).";

		// String query = "Which scenario produces higher ecosystem risk: biodiversity
		// −30% or tree cover −30%?";
		// String query = "Compare hydrological stress and biodiversity stress in terms
		// of ecosystem resilience.";
		//String query = "Which variables in the dataset capture the main ecological dynamics of the basin?";
		 //String query = "How does biodiversity affect ecosystem stability?";
		
		//FAULTY QUERIES:
		
		String query = "Compare a scenario with lower biodiversity against a scenario with increased temperature in terms of ecosystem risk.";
		//String query = "Which environmental variables are explicitly included in the dataset?";
		
		DigitalTwin dt = new DigitalTwin();

		String answer = dt.manageRequest(query);
		System.out.println("\nQUERY:");
		System.out.println(query);
		System.out.println("\nINTERPRETATION:");
		System.out.println(answer);
		System.out.println("\n---------------------------");

	}

}
