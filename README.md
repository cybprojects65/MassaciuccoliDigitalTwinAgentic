# MassaciuccoliDigitalTwinAgentic

An **Agentic benchmark version** for a Digital Twin of **Lake Massaciuccoli**, born as a benchmark for the Reactive agent in [`EcosystemDigitalTwin`](https://github.com/cybprojects65/EcosystemDigitalTwin).

---

## Overview

`MassaciuccoliDigitalTwinAgentic` implements an LLM-driven, multi-agent Digital Twin architecture for monitoring, analyzing, and simulating environmental scenarios for the **Massaciuccoli Lake** ecosystem. It serves as an agentic counterpart and benchmark suite to evaluate against the reactive architecture in [`cybprojects65/EcosystemDigitalTwin`](https://github.com/cybprojects65/EcosystemDigitalTwin).

### Relationship to `EcosystemDigitalTwin`

* **Baseline / Reactive Reference:** [`https://github.com/cybprojects65/EcosystemDigitalTwin`](https://github.com/cybprojects65/EcosystemDigitalTwin) (Reactive agent architecture)
* **This Repository:** [`https://github.com/cybprojects65/MassaciuccoliDigitalTwinAgentic`](https://github.com/cybprojects65/MassaciuccoliDigitalTwinAgentic) (Agentic benchmark version for the Massaciuccoli Lake Digital Twin)

---

## Architecture & Repository Structure

The codebase is organized under `src/it/cnr/ncss/` into modular packages handling orchestration, specialized ecological/risk agents, statistical/ML models, LLM integration, and Retrieval-Augmented Generation (RAG):

```text
MassaciuccoliDigitalTwinAgentic/
├── README.md
├── LICENSE
└── src/
    └── it/cnr/ncss/
        ├── orchestrator/       # Routing, Digital Twin core, interactive chat & benchmarking
        │   ├── DTEBenchmarker.java   # Main entry point to run all benchmark queries
        │   ├── DTEChatterbot.java    # Interactive conversational interface
        │   ├── DigitalTwin.java      # Digital Twin coordination logic
        │   ├── Router.java           # Intent classification and agent routing
        │   ├── Intents.java
        │   └── QueryIntent.java
        ├── detectors/
        │   ├── models/         # Ecological Niche Modeling (ENM), spatial, SHAP & RF models
        │   │   ├── ASCManager.java
        │   │   ├── CorrelationModel.java
        │   │   ├── ENMManager.java
        │   │   ├── GBIFManager.java
        │   │   ├── KernelShapExplainer.java
        │   │   ├── RandomForestModel.java
        │   │   ├── SpatialAnalysis.java
        │   │   └── StatisticalExplainer.java
        │   └── tasks/          # Specialized domain agents, tools, tasks & scenario engines
        │       ├── CorrelationAgent.java
        │       ├── DataAgent.java
        │       ├── ENMAgent.java
        │       ├── RiskComparisonAgent.java
        │       ├── RiskImportanceAgent.java
        │       ├── RiskVariationAgent.java
        │       ├── ScenarioEngine.java
        │       └── ...
        ├── llm/                # LLM client, embeddings, knowledge base & Ollama integration
        │   ├── Llm.java
        │   ├── Embedding.java
        │   ├── KbManager.java
        │   └── Ollama*.java
        ├── rag/                # Retrieval-Augmented Generation pipeline
        │   └── Rag.java
        └── utils/              # Configuration and DTO utilities
            ├── Config.java
            ├── LiveUpdateFile.java
            ├── StringUtilsDTO.java
            └── UtilsDTO.java
```

---

## Running the Benchmark

To evaluate the agentic Digital Twin across the full suite of benchmark queries:

1. **Configure Environment & LLM Backend:**
   Ensure your local LLM service (e.g., **Ollama**) and any required datasets/models configured in `it.cnr.ncss.utils.Config` are available.
2. **Prepare Benchmark Queries:**
   Verify that the benchmark queries are defined in `question_batch_processing/queries_to_test.txt`.
3. **Execute `DTEBenchmarker`:**
   Run **`it.cnr.ncss.orchestrator.DTEBenchmarker`**—this is the main class to execute over all benchmark queries reported in `question_batch_processing`.

```bash
# Example execution (adjust classpath and build output directory as needed)
java -cp <classpath> it.cnr.ncss.orchestrator.DTEBenchmarker
```

> **Interactive Mode:** For single-query or conversational interaction outside of batch benchmarking, use `it.cnr.ncss.orchestrator.DTEChatterbot`.

---

## Key Capabilities & Agents

* **Intent Routing (`Router`):** Classifies incoming natural-language ecological queries and dispatches them to specialized tasks and agents.
* **Data & Correlation (`DataAgent`, `CorrelationAgent`):** Queries environmental tables and computes variable correlations across Massaciuccoli Lake datasets.
* **Ecological Niche Modeling (`ENMAgent`, `LocalMaxEntBackend`, `GBIFManager`):** Evaluates species distribution and habitat suitability.
* **Risk & Scenario Analysis (`RiskComparisonAgent`, `RiskImportanceAgent`, `RiskVariationAgent`, `ScenarioEngine`):** Performs feature importance (including KernelSHAP and statistical explainers), risk comparisons, and counterfactual environmental scenario simulations.
* **RAG & Knowledge Base (`Rag`, `KbManager`):** Grounds agent responses with domain knowledge and embeddings.

---

## License

Licensed under the **Apache License, Version 2.0**. See the [LICENSE](LICENSE) file for details.