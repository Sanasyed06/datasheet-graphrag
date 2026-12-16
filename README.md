# Datasheet GraphRAG (Java / Spring Boot)

A **GraphRAG** question-answering system for the Simplex datasheet
**S4098-0019 – TrueAlarm Analog Sensors (Photoelectric and Heat, Standard Bases and Accessories)**,
written in **Java 21 + Spring Boot 4**.

It implements the Microsoft GraphRAG approach in plain Java: instead of only searching text chunks
(classic RAG), it uses an LLM to build a **knowledge graph** of the datasheet (products, bases, relays,
control units, ratings, standards ...), groups the graph into **communities**, writes a **report** per
community, and answers questions from the graph.

```
datasheet-graphrag/
├── data/                         ← the PDF(s) to index (S4098-0019 is included)
├── src/main/java/.../graphrag/
│   ├── ingest/   PdfTextExtractor     PDF → text (Apache PDFBox), page markers, header/footer removal
│   ├── index/    TextChunker          overlapping word chunks, tracks page numbers
│   │             GraphExtractor       LLM extracts entities + relationships (with "gleaning" follow-ups)
│   │             ExtractionParser     parses the GraphRAG tuple format
│   │             GraphMerger          de-duplicates nodes/edges, LLM summarizes descriptions
│   │             Louvain              community detection (modularity clustering, hand-written)
│   │             CommunityDetector    hierarchical communities (large ones are split into levels)
│   │             CommunityReporter    LLM writes a JSON report for each community
│   │             Indexer              runs the whole pipeline
│   ├── query/    LocalSearch          entity-centric search (specific questions)
│   │             GlobalSearch         map-reduce over community reports (broad questions)
│   │             BasicSearch          plain vector RAG, for comparison
│   ├── llm/      OpenAiCompatibleClient (Spring RestClient, retries)  + CachingLlmClient (disk cache)
│   ├── store/    IndexStore (output/index.json)  + GraphMlExporter (output/graph.graphml)
│   ├── api/      GraphRagController   REST API
│   └── cli/      CliRunner            command-line mode
├── src/main/resources/prompts/   all LLM prompts (editable text files)
├── src/main/resources/application.yml   all settings
├── src/test/                     JUnit tests, run fully offline with a fake LLM
├── .env.example                  template for your API key
└── mvnw / mvnw.cmd               Maven wrapper (no Maven install needed)
```

## Steps

### 1. Prerequisites

- **JDK 21 or newer** (`java -version`). Maven is *not* required; the wrapper downloads it.
- An **OpenAI API key** (platform.openai.com → API keys; the account needs billing enabled).
  Alternatives: Azure OpenAI, a **free Google Gemini key** (fast; see
  [Run for free with Gemini](#run-for-free-with-gemini-fast)), or a **free local model through
  Ollama, with no key** (slow; see [Run for free with Ollama](#run-for-free-with-ollama-no-api-key)).

### 2. Configure the API key

```powershell
Copy-Item .env.example .env      # Windows   (macOS/Linux: cp .env.example .env)
notepad .env                     # replace <API_KEY> with your key
```

Or set the environment variable `OPENAI_API_KEY` instead. Never commit or share `.env`.

### 3. Build and test

```powershell
.\mvnw.cmd clean package         # macOS/Linux: ./mvnw clean package
```

This compiles, runs the tests (offline, no API key needed), and creates
`target\datasheet-graphrag-1.0.0.jar`.

### 4. Build the knowledge graph (index)

```powershell
java -jar target\datasheet-graphrag-1.0.0.jar index
```

Output:

```
1/6 Loaded 1 PDF(s) ...
2/6 Split into 8 text units
3/6 Extracted graph: N entities, M relationships
4/6 Detected K communities in L level(s)
5/6 Wrote K community reports
6/6 Embedded ...
Index saved to output\index.json
```

It takes a few minutes and costs well under 1 USD with `gpt-4.1` for this 6-page datasheet.
LLM replies are cached in `cache\`, so re-running is fast and free.
To index other datasheets, put the PDFs in `data\` and run `index` again.

### 5. Ask questions (CLI)

```powershell
java -jar target\datasheet-graphrag-1.0.0.jar query "Which sensor bases support a supervised relay, and which relay does each need?"
java -jar target\datasheet-graphrag-1.0.0.jar query --mode=global "Summarize the product families in this datasheet"
java -jar target\datasheet-graphrag-1.0.0.jar query --mode=basic "What are the heat sensor temperature thresholds?"
java -jar target\datasheet-graphrag-1.0.0.jar query --show-context "Is the 4098-9791 base compatible with the 2120 CDT?"
java -jar target\datasheet-graphrag-1.0.0.jar stats
```

| Mode | Use for | How it works |
| --- | --- | --- |
| `local` (default) | Specific questions: a part number, rating, compatibility | Finds the closest entities (part numbers in the question are matched exactly), adds their relationships, community reports and source text, then answers |
| `global` | Broad questions about the whole datasheet | Map: each batch of community reports → scored key points. Reduce: best points → one answer |
| `basic` | Baseline comparison | Classic RAG: top-k similar text chunks |

Answers cite their evidence, e.g. `[Data: Entities (3, 7); Relationships (12); Sources (2)]`.
`--show-context` prints exactly what the LLM was given.

After the answer, the CLI lists the datasheet figures it used (see
[Images in answers](#images-in-answers)), with the path of each cropped PNG under `output\figures\`.

### 6. Run the web page and REST service (optional)

```powershell
java -jar target\datasheet-graphrag-1.0.0.jar      # add --spring.profiles.active=gemini for Gemini
```

Open http://localhost:8080: type a question, pick a mode, and the answer appears with the
datasheet figures it used (click a figure to enlarge it). A link like
`http://localhost:8080/?q=What+relay+does+the+4098-9780+base+use%3F&mode=local` asks that question on load.

The **Knowledge graph** link (http://localhost:8080/graph.html) draws the graph itself: every entity
as a dot (bigger = more connections), every relationship as a line (hover to read it), coloured by
community or by type. Click a dot to see its description, its community summary and its
relationships; `graph.html?focus=4098-9780` opens on one entity. The drawing library (vis-network)
is loaded from unpkg.com, so this page needs internet access.

```powershell
# Ask a question
Invoke-RestMethod -Method Post http://localhost:8080/api/query -ContentType 'application/json' `
  -Body '{"question":"What relay does the 4098-9780 base use?","mode":"local"}'
# Other endpoints
Invoke-RestMethod http://localhost:8080/api/stats              # index summary
Invoke-RestMethod http://localhost:8080/api/entities/4098-9780  # one node and its neighbours
Invoke-RestMethod http://localhost:8080/api/graph               # all nodes, edges and communities
Start-Process http://localhost:8080/api/figures/0/3/2.png       # figure 2 of page 3 (cropped) as PNG
Start-Process http://localhost:8080/api/pages/0/3.png           # page 3 of document 0 as PNG
Invoke-RestMethod -Method Post http://localhost:8080/api/index  # re-index
```

curl: `curl -X POST localhost:8080/api/query -H "Content-Type: application/json" -d "{\"question\":\"...\"}"`

### 7. Look at the graph (optional)

Open `output\graph.graphml` in [Gephi](https://gephi.org) or [yEd](https://www.yworks.com/products/yed),
or import it into Neo4j (APOC `apoc.import.graphml`). Nodes carry `type`, `description` and `community`.

## Run for free with Gemini (fast)

Google's Gemini API has a free tier and an OpenAI-compatible endpoint. The model runs in Google's
cloud, so indexing takes a few minutes on any PC. Settings are in
`src/main/resources/application-gemini.yml`, switched on with `--spring.profiles.active=gemini`.

1. Open https://aistudio.google.com/apikey, sign in with a Google account, and click
   **Create API key**. No credit card is needed.
2. Give the key to the app, either in `.env` (one line: `GEMINI_API_KEY=your-key`) or for the current
   terminal only:
   ```powershell
   $env:GEMINI_API_KEY = "your-key"
   ```
3. Build (step 3 above), then index and ask with the `gemini` profile:
   ```powershell
   java -jar target\datasheet-graphrag-1.0.0.jar index --spring.profiles.active=gemini
   java -jar target\datasheet-graphrag-1.0.0.jar query --spring.profiles.active=gemini "Which sensor bases support a supervised relay?"
   ```

The free tier allows only a few requests per minute. When it's reached, the app waits and retries
on its own, so you may see `retry ... in ... ms` lines. Google may use free-tier prompts to improve
its products: fine for this public datasheet, not for confidential documents.

## Run for free with Ollama (no API key)

[Ollama](https://ollama.com) runs an open model on your own PC. All its settings are in
`src/main/resources/application-ollama.yml`, switched on with `--spring.profiles.active=ollama`
(no `.env` needed).

1. Install Ollama from https://ollama.com/download. A llama icon appears in the system tray.
2. Give it a context window large enough for the prompts, then quit Ollama from the tray and start it again:
   ```powershell
   setx OLLAMA_CONTEXT_LENGTH 16384
   ```
3. In a **new** terminal, download the models (one time, about 5 GB):
   ```powershell
   ollama pull qwen2.5:7b
   ollama pull nomic-embed-text
   ```
4. Build (step 3 above), then index and ask with the `ollama` profile:
   ```powershell
   java -jar target\datasheet-graphrag-1.0.0.jar index --spring.profiles.active=ollama
   java -jar target\datasheet-graphrag-1.0.0.jar query --spring.profiles.active=ollama "Which sensor bases support a supervised relay?"
   ```

On a laptop without a GPU a 7B model writes about 4 tokens per second, so indexing takes
**1–2 hours or more** (much longer on a 2-core PC; use Gemini there) and each answer a few minutes. Replies are cached, so if indexing is interrupted,
running it again continues where it stopped. For a faster but weaker run, use a 3B model:
`ollama pull qwen2.5:3b`, then add `--graphrag.llm.chat-model=qwen2.5:3b` to both commands.
Don't mix models: delete `output\` before re-indexing with a different model.

## Questions about pictures and diagrams

PDF text extraction can't see photos, wiring diagrams or dimension drawings. With
`graphrag.ingest.describe-images=true`, indexing also renders every page as an image and asks a
vision model to describe its figures: part numbers, terminals, connections and dimensions
(`prompts/describe_page_figures.txt`). The description is added to that page's text under
`[Figures on page N]`, so it goes into the knowledge graph and answers can cite it.

- **Gemini profile:** on by default.
- **OpenAI:** add `--graphrag.ingest.describe-images=true` to the `index` command (`gpt-4.1` reads images).
- **Ollama:** the default text model can't read images. Pull a vision model (`ollama pull llava`) and add
  `--graphrag.ingest.describe-images=true --graphrag.llm.vision-model=llava`.

It costs one extra LLM call per page (6 for this datasheet). After turning it on, run `index` again;
example question: `query "What are the dimensions of the 4098-9733 heat sensor with base?"`.

### Images in answers

When a question needs a picture, the answer also returns the datasheet pages that show it
(`AnswerImages`):

1. **Only visual questions get images**: questions about appearance, photos, diagrams, drawings,
   dimensions, wiring or mounting ("What does the 2098-9808 look like?", "What are the dimensions of
   the 4098-9733?"). Questions about ratings or compatibility get none.
2. The citations in the answer (`Sources`, `Entities`, `Relationships`, `Reports`) are traced back to
   their text chunks and pages. If the index has figure descriptions, only pages with figures are kept.
3. If the question names a part number, only pages that mention it are kept. Of the rest, only
   pages whose figures match the question about as well as the best page are kept.
4. **Only the figure you need, not the whole page**: each figure (the embedded picture plus its
   "Figure N: ..." caption) is located in the PDF (`PdfFigureFinder`) and cropped out. On a page with
   several figures, only those whose caption names the question's part number are kept, else those
   whose caption matches the most question words. So "How tall is the 4098-9733?" returns only
   "Figure 5: 4098-9733 heat sensor with base". Pages with no embedded pictures (tables and vector
   drawings) are returned whole. At most `graphrag.query.max-images` (default 3) images are returned.

The REST answer has an `images` list (`documentId`, `fileName`, `page`, `figure`, `caption`, `url`).
`GET /api/figures/{documentId}/{page}/{figure}.png` returns one cropped figure (cached in
`output\figures\`), and `GET /api/pages/{documentId}/{page}.png` a whole page (cached in `output\pages\`).
No re-index is needed: figures are found from the PDF when first asked for.
Without describe-images, the cited pages of visual questions are used.

## How it works

### Indexing (`Indexer`)

1. **PDF → text**: PDFBox extracts each page; lines repeated on most pages (running headers/footers)
   are removed and `[Page N]` markers are added so answers can cite pages. Optionally, a vision model
   describes each page's figures (see above).
2. **Chunking**: 450-word windows with 90 words of overlap.
3. **Graph extraction**: for each chunk the LLM returns entities and relationships in the GraphRAG
   tuple format. The prompt (`prompts/extract_graph.txt`) is tuned for datasheets: every part number is an
   entity, selection-chart rows become compatibility edges, "NOT COMPATIBLE" is kept explicit, and
   ratings keep exact values and units. A follow-up "gleaning" turn picks up missed items.
4. **Merging**: same-name entities merge; edges between the same pair merge with summed weight;
   multiple descriptions are summarized by the LLM.
5. **Communities**: Louvain modularity clustering groups closely related entities; communities larger
   than `max-cluster-size` are clustered again, giving a hierarchy (level 0 = broadest).
6. **Community reports**: the LLM writes a title, summary, importance rating and findings per community
   (deepest level first, so large communities can reuse their children's summaries).
7. **Embeddings** for chunks and entities; everything is saved to `output/index.json`.

### Querying

- **Local search** = vector similarity + graph traversal: entities → neighbours/relationships →
  community reports → original text, packed into data tables with ids that the answer cites.
- **Global search** = map-reduce over community reports, which is what lets GraphRAG answer
  "whole-document" questions that plain RAG cannot.

### Design notes

- **Spring Boot 4 / Java 21**: records for the data model, virtual threads for parallel LLM calls
  (bounded by a semaphore, `graphrag.llm.concurrency`), `RestClient` for HTTP, Jackson 3 for JSON.
- **One jar, two modes**: CLI when the first argument is `index`/`query`/`stats`, otherwise a web server.
- **Provider-agnostic**: `LlmClient` interface; any OpenAI-compatible API (OpenAI, Azure, Ollama) works
  by configuration. Retries with exponential backoff on 429/5xx.
- **Disk cache** (`CachingLlmClient`, SHA-256 of model + prompt) makes re-indexing cheap and reproducible.
- **Testable offline**: `FakeLlmClient` answers every prompt deterministically, so the full pipeline
  (PDF → graph → communities → reports → all three searches) runs in `mvnw test` with no key.
- The API key can be absent at startup (`@Lazy` LLM bean), so `stats` and the server start without it.
- Microsoft GraphRAG (Python) uses Leiden clustering and also extracts "claims"; this implementation uses
  Louvain (equivalent for a single datasheet) and leaves out claims.

## Configuration

All settings are in `src/main/resources/application.yml` (or override on the command line, e.g.
`java -jar target\datasheet-graphrag-1.0.0.jar index --graphrag.llm.chat-model=gpt-4.1-mini`).

| Setting | Default | Meaning |
| --- | --- | --- |
| `graphrag.llm.chat-model` | `gpt-4.1` | Model for extraction, reports and answers |
| `graphrag.llm.embedding-model` | `text-embedding-3-small` | Embedding model |
| `graphrag.llm.concurrency` | `4` | Parallel LLM calls |
| `graphrag.llm.max-output-tokens` | `4000` | Maximum length of each LLM reply |
| `graphrag.ingest.describe-images` | `false` (`true` in the gemini profile) | Let a vision model describe the figures on each page (see below) |
| `graphrag.llm.vision-model` | same as chat model | Model used to read page images |
| `graphrag.chunking.size-words` / `overlap-words` | `450` / `90` | Chunk size |
| `graphrag.extraction.max-gleanings` | `1` | Extra extraction passes per chunk |
| `graphrag.communities.max-cluster-size` | `10` | Split communities larger than this |
| `graphrag.query.top-entities` | `10` | Entities used by local search |
| `graphrag.query.max-images` | `3` | Figure/page images returned with an answer (`0` turns it off) |

After changing models or extraction settings, delete `output\` (and `cache\` if you want fresh LLM calls)
and run `index` again.

## Troubleshooting

| Problem | Fix |
| --- | --- |
| `No LLM API key configured` | Create `.env` (step 2) or set `OPENAI_API_KEY` (`GEMINI_API_KEY` for the gemini profile) |
| `No index found ... Run the 'index' command first` | Run step 4 |
| HTTP 401 | Wrong key; HTTP 429 `insufficient_quota` means billing is not set up |
| Gemini HTTP 503 "model is overloaded" | Google's free servers are busy. Wait a few minutes and run `index` again (finished steps are cached), or switch model: `--graphrag.llm.chat-model=gemini-3.1-flash-lite` |
| `mvnw` cannot download Maven | Behind a proxy: use an installed Maven (`mvn clean package`) |
