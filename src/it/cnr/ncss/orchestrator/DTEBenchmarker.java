package it.cnr.ncss.orchestrator;

import java.io.BufferedWriter;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

	public class DTEBenchmarker {

	    public static void main(String[] args) throws Exception {

	        Path benchmark = Paths.get(
	            "./question_batch_processing/queries_to_test.txt"
	        );

	        Path benchmarkResults = Paths.get(
	            "./question_batch_processing/Agentic_responses.csv"
	        );

	        List<String> queries = Files.readAllLines(
	            benchmark, StandardCharsets.UTF_8
	        );
	        
	        try (BufferedWriter writer = Files.newBufferedWriter(
	                benchmarkResults, StandardCharsets.UTF_8)) {

	            // UTF-8 BOM helps Excel recognise accented characters.
	            writer.write('\uFEFF');

	            writer.write("\"questions\",\"answers\"\r\n");

	            int i = 1;

	            for (String query : queries) {
	                DigitalTwin dt = new DigitalTwin();
	                String response = dt.manageRequest(query);

	                if (response == null) {
	                    response = "";
	                }

	                // Remove complete reasoning blocks, including multiline ones.
	                response = response.replaceAll(
	                    "(?s)<think>.*?</think>", ""
	                ).trim();

	                //Files.write(Paths.get("myfile.txt"), "the text".getBytes(), StandardOpenOption.APPEND);
	                
	                writer.write(csvField(query));
	                writer.write(',');
	                writer.write(csvField(response));
	                writer.write("\r\n");

	                System.out.println("QUESTION " + i);
	                System.out.println(query);
	                System.out.println("ANSWER");
	                System.out.println(response);
	                System.out.println("-------------------------------");

	                i++;
	            }
	        }

	        System.out.println("Benchmarking finished.");
	    }

	    private static String csvField(String value) {
	        // Preserve embedded line breaks, normalising their representation.
	        String normalised = value
	            .replace("\r\n", "\n")
	            .replace("\r", "\n");

	        // Escape embedded quotes and enclose the entire field in quotes.
	        return "\"" + normalised.replace("\"", "\"\"") + "\"";
	    }
	}
	
	/*
public static void main(String[] args) throws Exception{

		String benchmark = "C:\\Users\\ashto\\eclipse-workspace\\DigitalTwinLegacy\\question_batch_processing\\queries_to_test.txt";
		String benchmarkResults = "C:\\Users\\ashto\\eclipse-workspace\\DigitalTwinLegacy\\question_batch_processing\\JAssagent.txt";
		
		List<String> allLines = Files.readAllLines(new File(benchmark).toPath());
		BufferedWriter bw = new BufferedWriter(new FileWriter(new File(benchmarkResults)));
		
		
		int i = 1;
		for (String query : allLines) {
		    DigitalTwin dt = new DigitalTwin();
		    String response = dt.manageRequest(query);
		    
		    System.out.println("full response:\n"+response);
		    
		    if (response.contains("<think>")) {
		    	
		    	response = response.substring(response.indexOf("</think>")+"</think>".length()).trim();
		    	
		    }
		    response = response.replace("\"", "\"\"");
		    
		    response = response.replace("\r\n", "\n").replace("\r", "\n");
		    
		    bw.write("\"" + response + "\"\r\n");
		    System.out.println("-------------------------------");
		    System.out.println("QUERY");
		    System.out.println("-------------------------------");
		    System.out.println(query);
		    System.out.println("-------------------------------");
		    System.out.println("ANSWER");
		    System.out.println("-------------------------------");
		    System.out.println(response);
		    System.out.println("-------------------------------");
		    
		    System.out.print(i + " ");
		    if (i % 10 == 0) {
		        System.out.println("");
		    }
		    i++;
		}
		
		
		
		System.out.println("Benchmarking finished.");
		bw.close();
	}

*/


