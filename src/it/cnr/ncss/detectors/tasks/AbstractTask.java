package it.cnr.ncss.detectors.tasks;

import java.io.File;
import java.util.List;

import it.cnr.ncss.llm.Llm;
import it.cnr.ncss.utils.Config;
import it.cnr.ncss.utils.StringUtilsDTO;

public abstract class AbstractTask {

	public Llm llm;
	public String answerFile = "./task_prompts/abstract_answer.txt";
	public String referenceCollection = "pdf_documents";
	public String referenceFolder = "./pdfs/";
	public Config conf = new Config();
	public static String REFORMULATE_ANSWER = "Please, reformulate the question";
	
	public int top_k = 8;
	public double similarity = 0.4;
	public boolean produce_tech_report = false;
	public AbstractTask(Llm ollama) throws Exception {

		top_k = Integer.parseInt(conf.getProperty("top_k"));
		similarity = Double.parseDouble(conf.getProperty("similarity"));
		produce_tech_report = Boolean.parseBoolean("produce_tech_report");
				
		this.llm = ollama;
	}

	public abstract String handle(String question) throws Exception;
	
	/*
	public String handle(String question) throws Exception {

		System.out.println("\n========== HANDLING GENERAL QUESTION ==========");

		String response;

		try {
			String ragResponse = generateAnswer(question);

			if (ragResponse == null || ragResponse.contains("No relevant information")) {
				System.out.println("[ATASK] Switching to LLM fallback");
				response = generateFallback(question);
			} else {
				response = ragResponse;
			}

		} catch (Exception e) {
			System.out.println("[ATASK ERROR] " + e.getMessage());
			response = generateFallback(question);
		}

		return response;

	}
*/
	

	
	public String buildPrompt(String query, List<String> docs, String promptFile) throws Exception{
		
		return llm.buildPrompt(query, docs,answerFile);
		
	}
	
	public String generateAnswer(String query) {

		System.out.println("\n[RAG-GENERAL] START");

		try {
			List<String> docs = llm.retrieveDocuments(query, referenceCollection, new File(referenceFolder), top_k,
					similarity);

			System.out.println("[RAG-GENERAL] Retrieved docs: " + docs.size());

			if (docs.isEmpty()) {
				docs = null;
			}

			String prompt = buildPrompt(query, docs, answerFile);
			String raw = llm.send(prompt);

			if (raw == null || raw.isBlank() || raw.contains("Interpretation not available")) {
				return REFORMULATE_ANSWER;
			}

			return raw.trim();

		} catch (Exception e) {
			System.out.println("[RAG-GENERAL ERROR] " + e.getMessage());
			return "An error occurred while generating the answer.";
		}
	}

	public String summariseKBAnswer(String query) {

		System.out.println("\n[SUMMARISATION] START");

		try {
			List<String> docs = llm.retrieveDocuments(query, referenceCollection, new File(referenceFolder), top_k,
					similarity);

			System.out.println("[SUMMARISATION] Retrieved docs: " + docs.size());

			if (docs.isEmpty()) {
				docs = null;
			}

			String context = "";
			String raw = "";
			if (docs != null) {
				context = String.join("\n\n", docs.stream().toList());
			
				context = "Summarise the following text. Only return the summary. Do not say 'this study' or mention the research methodology. Treat all information provided as established environmental facts. Use assertive, definitive language. Avoid academic qualifiers like 'modeling suggests,' 'results show,' or 'the research indicates.' State the conclusions as certainties."
						+ "\n"+context;
			
			String prompt = """
					%s
					""".formatted(context);

			raw = llm.send(prompt);
				
				
			}
			if (raw == null || raw.isBlank() || raw.contains("Interpretation not available")) {
				return "";
			}

			return raw.trim();

		} catch (Exception e) {
			System.out.println("[SUMMARISATION ERROR] " + e.getMessage());
			return "An error occurred while generating the answer.";
		}
	}

	public String produceTechnicalReport(String text) {

		System.out.println("\n[TECHREP] START");

		try {
			String raw = "";
			
			String context = "Organise and revise the following text into a short technical structured report:"+
					"avoid adding **Date:** [Insert Date] header"
						+ "\n"+text;
			
			String prompt = """
					%s
					""".formatted(context);

			raw = llm.send(prompt);
				
			if (raw == null || raw.isBlank() || raw.contains("Interpretation not available")) {
				return text;
			}

			return raw.trim();

		} catch (Exception e) {
			System.out.println("[TECHREP ERROR] " + e.getMessage());
			return "An error occurred while generating the answer.";
		}
	}

}
