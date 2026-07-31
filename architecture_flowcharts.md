# DocuMind Architecture Flowcharts

> [!NOTE]
> Updated to match the current codebase. Key differences from the old diagram are called out below.

## Key Changes from Old Diagram

| Area | Old Diagram | Current Architecture |
|---|---|---|
| **Query Preprocessing** | Not present | `QueryPreprocessor` → `TranslationPreprocessorImpl` (Lingua language detection + LLM translation + Redis cache) |
| **Retrieval Modes** | `RANKED` / `WHOLE_DOCUMENT` only | Three modes: `RANKED_RETRIEVAL` / `CONTIGUOUS` / `WHOLE_DOCUMENT` |
| **Structural Queries** | Not present | `isStructuralQuery` flag → `retrieveDocumentStructure()` path in Orchestrator |
| **Visual Pipeline** | Hybrid vector search + Rerank (Pinecone) | Proximity-based SQL lookup: Tier 1 Same Section → Tier 2 Same Document (from Postgres `document_chunks`) |
| **Context Expansion** | Not present | `expandContext()` fetches ±1 neighbor chunks from Postgres after multi-signal ranking |
| **SSE Transport** | `Redis Channel: 'chat-tokens:id'` (Pub/Sub) | `Redis Stream: 'chat-stream:{messageId}'` + `StreamReceiver` for reliable ordered delivery |
| **Ingestion Wait** | Not detailed | `LlmWorkerService` checks `inflightJobIds` and polls `SessionUploadState` with exponential backoff before processing |
| **Voice Input** | Not present | Separate Python `voice-service` (FastAPI + Faster-Whisper) for STT |
| **Suggested Questions** | Not detailed | `SuggestedQuestionsService` fires async after every response |
| **CONTIGUOUS Mode** | Not present | Anchor → sectionPath expansion, falls back to RANKED on low confidence |

---

## 1. Full Architecture Flowchart (Updated)

```mermaid
flowchart TD
    %% Styling
    classDef input fill:#f9d0c4,stroke:#333,stroke-width:2px;
    classDef api fill:#bbf,stroke:#333,stroke-width:2px;
    classDef db fill:#fdb,stroke:#333,stroke-width:2px;
    classDef worker fill:#dfd,stroke:#333,stroke-width:2px;
    classDef router fill:#ffd,stroke:#333,stroke-width:2px;
    classDef process fill:#eee,stroke:#333,stroke-width:1px;
    classDef final fill:#d4f1f4,stroke:#333,stroke-width:2px;
    classDef newFeature fill:#e6ccff,stroke:#6a0dad,stroke-width:2px;

    %% Entry Point
    User(("User Query")):::input
    VoiceService["Voice Service<br/>(FastAPI + Whisper STT)"]:::newFeature
    User -.->|"Voice Input"| VoiceService
    VoiceService -.->|"Transcribed Text"| ChatAPI

    ChatAPI["ChatService"]:::api
    RedisJobs{{"Redis Stream:<br/>'chat_jobs'"}}:::db
    LlmWorker["LlmWorkerService"]:::worker

    User -->|"1. submitMessage"| ChatAPI
    ChatAPI -->|"2. Push Job<br/>(messageId, sessionId,<br/>query, model, inflightJobIds)"| RedisJobs
    RedisJobs -->|"3. Poll & Lock<br/>(Consumer Group)"| LlmWorker

    %% Step 3.5: Ingestion Wait
    LlmWorker -->|"3.5 Check inflightJobIds"| IngestionWait{"Inflight Docs<br/>Still Ingesting?"}:::router
    IngestionWait -- "Yes (poll ≤ 120s)" --> WaitLoop["Exponential Backoff<br/>Publish WAITING_FOR_DOCUMENTS SSE"]:::process
    WaitLoop --> IngestionWait
    IngestionWait -- "No / Timeout" --> TopicShift

    %% Step 4: Topic Shift
    TopicShift["TopicShiftDetectorService"]:::worker
    LlmWorker -.->|"4. detectTopicShift"| TopicShift
    TopicShift -- "Shift Detected (Async)" --> MemoryJobs{{"Redis Stream:<br/>'memory_jobs'"}}:::db
    MemoryJobs --> MemoryWorker["MemoryWorkerService"]:::worker
    MemoryWorker --> PostgresTimeline[("Postgres<br/>ConversationTimeline")]:::db
    MemoryWorker --> PineconeEpisode[("Pinecone<br/>Episodic Memory")]:::db

    %% Step 4.5: Query Preprocessing (NEW)
    TopicShift -->|"5. QueryPreprocessor"| QueryPrep["TranslationPreprocessorImpl<br/>(Lingua Detect → LLM Translate<br/>→ Redis Cache)"]:::newFeature

    %% Step 5: Context Building
    QueryPrep -->|"6. buildContext<br/>(retrievalQuery)"| ContextBuilder["ContextBuilderService"]:::worker
    ContextBuilder -->|"7. fetchHistoryBlock<br/>(Last 10 msgs from Postgres)"| HistoryBlock["History Block"]:::process
    HistoryBlock -->|"8. routeQuery"| Planner["PlannerService"]:::worker

    %% Phase 1: Fast Intent Routing
    FastIntent{"FastIntentService<br/>(Regex/Rule Check)"}:::router
    Planner --> FastIntent

    DirectFast["Bypass Retrieval<br/>(DirectExecutionPlan)"]:::process
    FastIntent -- "GREETING_ACK" --> DirectFast
    FastIntent -- "BOT_QA" --> DirectFast
    FastIntent -- "SESSION_INFO" --> DirectFast
    FastIntent -- "META_HISTORY" --> DirectFast
    FastIntent -- "CLARIFICATION" --> DirectFast

    %% Phase 2: Unified LLM Routing
    LLMRouter{"Unified LLM Router<br/>(Gemini 3.1 Flash Lite)"}:::router
    FastIntent -- "No Match (Complex Query)" --> LLMRouter

    subgraph Router_Classification ["Router Classification"]
        Strat_SINGLE["Strategy: SINGLE_SOURCE"]:::process
        Strat_META["Strategy: META_DOC_SEARCH"]:::process
        Strat_CONCEPT["Strategy: CONCEPT_EXPANSION"]:::process
        Strat_MEMORY["Strategy: TIMELINE_QUERY /<br/>EPISODIC_SUMMARY /<br/>SPECIFIC_TOPIC"]:::process

        Tier_DIRECT["Tier: DIRECT<br/>(1 Plan)"]:::process
        Tier_DECOMPOSE["Tier: DECOMPOSE<br/>(Multiple Plans)"]:::process
        Tier_ADAPTIVE["Tier: ADAPTIVE<br/>(Multi-Hop Search)"]:::process

        Mode_RANKED["Mode: RANKED_RETRIEVAL"]:::process
        Mode_CONTIG["Mode: CONTIGUOUS<br/>(Section Expansion)"]:::newFeature
        Mode_WHOLE["Mode: WHOLE_DOCUMENT"]:::process

        Visual_FLAG["Visual Search:<br/>true / false"]:::process
        Structural_FLAG["Structural Query:<br/>true / false"]:::newFeature
    end

    LLMRouter -.-> Strat_SINGLE & Strat_META & Strat_CONCEPT & Strat_MEMORY
    LLMRouter -.-> Tier_DIRECT & Tier_DECOMPOSE & Tier_ADAPTIVE
    LLMRouter -.-> Mode_RANKED & Mode_CONTIG & Mode_WHOLE & Visual_FLAG & Structural_FLAG

    LLMRouter -->|"Outputs ExecutionPlan"| ExecPlanSwitch{"Execution Plan Type"}:::router

    %% Memory Intent Routes
    DirectFast --> ExecPlanSwitch
    ExecPlanSwitch -- "Memory Intent<br/>(TIMELINE_QUERY)" --> TimelineDB[("Postgres<br/>ConversationTimeline")]:::db
    ExecPlanSwitch -- "Memory Intent<br/>(EPISODIC_SUMMARY)" --> TimelineDB
    ExecPlanSwitch -- "Memory Intent<br/>(SPECIFIC_TOPIC)" --> PineconeMemSearch[("Pinecone<br/>Messages Index<br/>(similaritySearch)")]:::db
    TimelineDB --> PromptBuilder
    PineconeMemSearch --> PromptBuilder

    %% Standard Retrieval Paths
    ExecPlanSwitch -- "StaticExecutionPlan<br/>(Direct/Decompose)" --> Orchestrator["RetrievalOrchestrator"]:::worker

    %% Phase 3: Adaptive Retrieval Loop
    ExecPlanSwitch -- "AdaptiveExecutionPlan" --> AdaptiveLoop{"Adaptive Loop<br/>iteration ≤ maxIterations?"}:::router
    AdaptiveLoop -- "Yes" --> Orchestrator

    %% Phase 4: Retrieval Orchestration
    Orchestrator --> StructuralCheck{"isStructuralQuery?"}:::router
    StructuralCheck -- "Yes" --> StructuralRet["retrieveDocumentStructure<br/>(Fetch HEADING / TOC chunks<br/>from Postgres)"]:::newFeature
    StructuralRet -- "Found" --> RankAssembly
    StructuralRet -- "Not Found<br/>(Fallback)" --> ModeSwitch

    StructuralCheck -- "No" --> ModeSwitch{"Retrieval Mode"}:::router

    %% 4a. WHOLE_DOCUMENT Branch
    ModeSwitch -- "WHOLE_DOCUMENT<br/>& target docs exist" --> WholeDocRet["Fetch all chunks of document<br/>(Cap at 60 chunks)"]:::process
    WholeDocRet --> RankAssembly

    %% 4b. CONTIGUOUS Branch (NEW)
    ModeSwitch -- "CONTIGUOUS" --> HybridRetContig["HybridRetrievalService<br/>(Anchor Retrieval)"]:::worker
    HybridRetContig --> ContiguousExpand["expandContiguous<br/>(sectionPath grouping →<br/>winner section →<br/>fetch all section chunks)"]:::newFeature
    ContiguousExpand --> RankAssembly

    %% 4c. RANKED_RETRIEVAL Branch
    ModeSwitch -- "RANKED_RETRIEVAL" --> HybridRet["HybridRetrievalService<br/>(Text Chunks)"]:::worker

    HybridRet --> ParallelSearch{"Parallel Search"}:::router
    ParallelSearch --> Pinecone[("Pinecone Vector DB<br/>Dense Search")]:::db
    ParallelSearch --> Postgres[("Postgres DB<br/>BM25 Keyword Search")]:::db

    Pinecone -->|"Top K dense"| RRF["Reciprocal Rank Fusion<br/>RRF_K=60"]:::process
    Postgres -->|"Top K keywords"| RRF

    RRF --> Diversity["Ensure Source Diversity<br/>Max 2 chunks per source"]:::process

    %% Phase 5: Reranking & Quality Check
    Diversity --> CrossRerank["RerankService<br/>Cross-Encoder Scoring<br/>(ONNX ms-marco-MiniLM)"]:::worker
    CrossRerank --> MultiSignal["MultiSignalRanker<br/>Boost Current Session Docs"]:::worker
    MultiSignal --> Threshold["Score Thresholding<br/>(≥ 0.005 or isImage)<br/>+ CONCEPT_EXPANSION Floor"]:::process
    Threshold --> ContextExpand["expandContext<br/>(Fetch ±1 neighbor chunks<br/>from Postgres)"]:::newFeature
    ContextExpand --> RankAssembly["Aggregated Retrieval<br/>Candidates"]:::process

    RankAssembly --> QualityCheck{"Quality Fallback Check<br/>(Confidence Threshold)"}:::router
    QualityCheck -- "Confidence < Threshold<br/>& Target is Specific" --> ScopeExpand["Expand Scope<br/>TARGET_DOCS → GLOBAL<br/>(scope_expansion SSE)"]:::process
    ScopeExpand --> Orchestrator

    %% Visual Pipeline (CHANGED: Now proximity-based SQL)
    QualityCheck -- "Confidence ≥ Threshold" --> VisualCheck{"isVisualSearch?"}:::router
    VisualCheck -- "Yes" --> VisualSQL["Proximity-Based Visual Lookup<br/>(SQL from Postgres)"]:::newFeature

    subgraph Visual_Pipeline ["Visual Pipeline (Proximity-Based)"]
        VisualTier1["Tier 1: Same sectionPath<br/>(findImages by source + sectionPath)"]:::process
        VisualTier2["Tier 2: Same Document<br/>(findImages by source only)"]:::process
        VisualSort["Sort by chunk index<br/>distance to cited text"]:::process
        VisualCap["Deduplicate & Cap at 15"]:::process
    end

    VisualSQL --> VisualTier1
    VisualTier1 -- "Empty" --> VisualTier2
    VisualTier1 -- "Found" --> VisualSort
    VisualTier2 --> VisualSort
    VisualSort --> VisualCap
    VisualCap --> VisualEvid["VisualEvidence List"]:::process

    VisualCheck -- "No" --> RetResult

    %% Returning to Adaptive Loop if needed
    VisualEvid --> RetResult["Retrieval Result"]:::process
    RetResult --> AdaptiveCheck{"Is Adaptive?"}:::router
    AdaptiveCheck -- "Yes" --> RetController["RetrievalController<br/>Analyze Gaps<br/>(LLM: SEARCH/REFINE/<br/>EXPAND/SWITCH_SOURCE/STOP)"]:::worker
    RetController -->|"Generate Next Hop Plan"| AdaptiveLoop
    AdaptiveCheck -- "No" --> MergeSwitch{"Merge Operation"}:::router
    AdaptiveLoop -- "Max Iterations Reached<br/>or STOP action" --> MergeSwitch

    %% Phase 6: Evidence Structuring & Prompt Assembly
    MergeSwitch -- "UNION<br/>(Deduplicate + Combine)" --> EvidStruct["EvidenceStructuringService<br/>(Dedup → Group by Source →<br/>Merge Adjacent → Chrono Sort)"]:::worker
    MergeSwitch -- "COMPARE<br/>(Group by entity/source)" --> EvidStruct
    MergeSwitch -- "NONE" --> EvidStruct

    VisualEvid -.->|"Injects Images"| EvidStruct
    EvidStruct --> PromptBuilder["ContextBuilderService<br/>.buildPrompt()"]:::worker

    PromptBuilder --> SystemPrompt["Select System Prompt<br/>(ragPrompt.st / generalPrompt.st)<br/>+ Strategy Directive<br/>(CONCEPT_EXPANSION /<br/>META_DOC_SEARCH / default)"]:::process
    SystemPrompt --> ResponseStyle["ModelFactory<br/>.injectResponseStyle<br/>(User Preference)"]:::process

    %% Phase 7: Generation & Streaming
    ResponseStyle --> GenLLM(("Generation LLM<br/>(User's Selected Model<br/>via ModelFactory)")):::api
    GenLLM -->|"Stream Tokens"| RedisStream{{"Redis Stream:<br/>'chat-stream:{messageId}'"}}:::db
    RedisStream -->|"StreamReceiver → SSE"| User

    %% Phase 8: Post-Processing & Memory
    GenLLM -->|"Full Response"| PostProc["Post-Processing"]:::process

    subgraph Post_Processing ["Post-Processing Pipeline"]
        CitExtract["CitationService<br/>(Extract & Publish SSE)"]:::process
        VisualPub["Publish Visuals SSE"]:::process
        MsgSave["Update Message<br/>(content, status=COMPLETED,<br/>citationsJson, visualsJson)"]:::process
        FollowUp["SuggestedQuestionsService<br/>(Async LLM → Cache)"]:::newFeature
    end

    PostProc --> CitExtract & VisualPub & MsgSave & FollowUp

    PostProc --> MemGating{"MemoryGatingService<br/>isMemorable?"}:::router
    MemGating -- "Yes & topScore ≥ 0.4" --> PineconeMem[("Pinecone<br/>Long-Term Memory<br/>(User-Assistant Pairs)")]:::db
    PineconeMem --> EpisodeAppend["TopicShiftDetector<br/>.appendAssistantResponse"]:::process
    MemGating -- "No" --> End(("End Request")):::final
    EpisodeAppend --> End
```

---

## 2. Brief Architecture Flowchart (Essence)

```mermaid
flowchart TD
    classDef input fill:#f9d0c4,stroke:#333,stroke-width:2px;
    classDef api fill:#bbf,stroke:#333,stroke-width:2px;
    classDef db fill:#fdb,stroke:#333,stroke-width:2px;
    classDef worker fill:#dfd,stroke:#333,stroke-width:2px;
    classDef router fill:#ffd,stroke:#333,stroke-width:2px;
    classDef process fill:#eee,stroke:#333,stroke-width:1px;
    classDef final fill:#d4f1f4,stroke:#333,stroke-width:2px;

    User(("User")):::input
    Chat["ChatService"]:::api
    Redis{{"Redis Stream"}}:::db
    Worker["LlmWorkerService"]:::worker

    User -->|"Message / Voice"| Chat
    Chat -->|"Push Job"| Redis
    Redis -->|"Poll & Lock"| Worker

    Worker --> TopicShift["Topic Shift Detection"]:::worker
    Worker --> QueryPrep["Query Preprocessor<br/>(Language Detection + Translation)"]:::worker

    QueryPrep --> Context["ContextBuilderService"]:::worker
    Context --> History["Fetch History<br/>(Last 10 msgs)"]:::process
    History --> Planner["PlannerService"]:::worker

    Planner --> FastCheck{"Fast Intent?"}:::router
    FastCheck -- "Yes<br/>(Greeting / BotQA /<br/>Session / Meta)" --> DirectPath["Skip Retrieval"]:::process
    FastCheck -- "No" --> LLMRouter["LLM Router<br/>(Gemini Flash Lite)"]:::router

    LLMRouter --> MemoryPath{"Memory<br/>Intent?"}:::router
    MemoryPath -- "Timeline /<br/>Episodic /<br/>Specific Topic" --> MemoryDB[("Memory<br/>Stores")]:::db
    MemoryDB --> Build

    MemoryPath -- "No" --> PlanType{"Plan Type"}:::router
    PlanType -- "Direct / Decompose" --> Retrieval
    PlanType -- "Adaptive" --> AdaptLoop["Adaptive Loop<br/>(max 2 hops)"]:::router
    AdaptLoop --> Retrieval

    subgraph Retrieval ["Retrieval Pipeline"]
        direction TB
        Mode{"Mode"}:::router
        Mode -- "RANKED" --> Hybrid["Hybrid Search<br/>(Pinecone Dense + Postgres BM25)"]:::worker
        Mode -- "CONTIGUOUS" --> Section["Section Expansion"]:::worker
        Mode -- "WHOLE_DOC" --> AllChunks["All Document Chunks"]:::process

        Hybrid --> RRF["RRF Fusion"]:::process
        RRF --> Rerank["Cross-Encoder<br/>Rerank (ONNX)"]:::worker
        Rerank --> MultiSig["Multi-Signal<br/>Ranking"]:::worker
        MultiSig --> Expand["Context<br/>Expansion (±1)"]:::process
    end

    Retrieval --> Quality{"Quality<br/>Check"}:::router
    Quality -- "Low Conf" --> ScopeExpand["Expand to<br/>Global Corpus"]:::process
    ScopeExpand --> Retrieval
    Quality -- "Pass" --> Visual{"Visual<br/>Search?"}:::router
    Visual -- "Yes" --> ImgSQL["Proximity SQL<br/>(Same Section → Same Doc)"]:::worker
    Visual -- "No" --> Build
    ImgSQL --> Build

    DirectPath --> Build
    Build["Evidence Structuring<br/>+ Prompt Assembly"]:::worker

    Build --> LLM(("Generation LLM<br/>(User's Model)")):::api
    LLM -->|"Stream via Redis"| User

    LLM --> PostProc["Post-Processing"]:::process
    PostProc --> Memory{"Memorable?"}:::router
    Memory -- "Yes" --> LTM[("Long-Term<br/>Memory")]:::db
    Memory -- "No" --> Done(("Done")):::final
    LTM --> Done

    TopicShift -.->|"Shift Detected"| EpisodeSave["Episode Summary<br/>(Async Worker)"]:::worker
    EpisodeSave -.-> LTM

    AdaptLoop -- "STOP / Max Reached" --> Build
```

---

## Reading Guide

### Full Diagram
The full diagram traces **every decision point** in the query pipeline:
- 🟣 **Purple nodes** = features that are new or changed compared to the old diagram
- 🟢 **Green nodes** = active services
- 🟡 **Yellow nodes** = routing/decision points
- 🟠 **Orange nodes** = data stores
- ⬜ **Gray nodes** = data transformations

### Brief Diagram
The brief diagram distills the architecture into its **core essence**:
- **Entry**: User → Chat → Redis → Worker
- **Understanding**: Topic Shift → Translation → History → Fast Intent → LLM Router
- **Retrieval**: 3 modes (Ranked/Contiguous/WholeDoc) → Rerank → Quality Check → Visual
- **Generation**: Prompt Assembly → LLM Stream → Post-Processing → Memory
