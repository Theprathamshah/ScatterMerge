# ✈️ ScatterMerge: Backend Architecture & Developer Guide

Welcome to the **ScatterMerge Backend Architecture & Developer Guide**. This document is designed to give you a complete, production-grade understanding of the ScatterMerge system. It contains high-detail Mermaid diagrams, system design breakdowns, and a file-by-file directory explaining every class, interface, record, enum, and configuration in the codebase.

---

## 🗺️ System Architecture & Operations Flow

### 1. High-Level Architecture (Component Diagram)
This diagram illustrates the separation of concerns between client requests, database management, high-concurrency executors, external flight providers, and the secure webhook dispatch system.

```mermaid
graph TD
    Client[Client / Frontend] <-->|1. HTTP request/poll| AggController[AggregationController]
    AggController <-->|2. Delegate job| AggOrchestrator[AggregationOrchestrator]
    
    subgraph Database Layer
        AggOrchestrator -->|3. Persist Job & Results| AggJobRepo[AggregationJobRepository]
        AggOrchestrator -->|3. Persist Provider Results| ProvRepo[ProviderResultEntityRepository]
        WebHookService -->|7. Persist Logs| WebHookRepo[WebhookDeliveryLogRepository]
    end

    subgraph Concurrency Core (Virtual Threads)
        AggOrchestrator -->|4. Trigger fanning-out| Engine[ScatterGatherEngine]
        Engine -->|5. Parallel request dispatch| Stubs[AirlineProviderClient SkyHigh/Oceanic/etc.]
        Engine -.->|5b. Exception fallback| Fallback[FallbackProviderFactory]
        Engine -->|5c. Compute metrics| Aggregator[ResultAggregator]
    end

    subgraph External Systems / Simulators
        Stubs <-->|HTTP GET| WireMock[WireMock Server Port 9090]
    end

    subgraph Secure Webhook Delivery
        AggOrchestrator -->|6. Trigger Async Dispatch| WebHookService[WebhookDispatcherService]
        WebHookService -->|6a. SHA-256 Sign| Hmac[HmacSecurityUtil]
        WebHookService -->|6b. Callback POST| Receiver[Client Callback Endpoint]
    end
```

---

### 2. Sequence Diagram: Lifecycle of a Search Query
This sequence diagram shows the step-by-step lifecycle of a client query, emphasizing where the asynchronous boundary splits and how virtual threads carry operations concurrently.

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant Controller as AggregationController
    participant Orchestrator as AggregationOrchestrator
    participant Engine as ScatterGatherEngine
    participant ClientStub as AirlineProviderClient
    participant WireMock as WireMock Server
    participant Fallback as FallbackProviderFactory
    participant Aggregator as ResultAggregator
    participant Webhook as WebhookDispatcherService
    participant DB as PostgreSQL Database

    Client->>Controller: POST /api/v1/flights/search (Origin, Destination, Date, WebhookUrl)
    activate Controller
    Controller->>Orchestrator: startAggregation(request)
    activate Orchestrator
    Orchestrator->>DB: Save AggregationJob (Status: PROCESSING)
    Orchestrator->>Orchestrator: Spawn processAggregationAsync(jobId, request)
    Note over Orchestrator: Asynchronous processing begins on Virtual Thread
    Orchestrator-->>Controller: Return generated jobId
    deactivate Orchestrator
    Controller-->>Client: HTTP 202 Accepted (jobId)
    deactivate Controller

    activate Orchestrator
    Note over Orchestrator, Engine: [Scatter Phase] Dispatch query in parallel
    Orchestrator->>Engine: execute(request)
    activate Engine
    
    par Airline 1: SkyHigh
        Engine->>ClientStub: fetchOffers() (SkyHigh)
        ClientStub->>WireMock: GET /api/v1/skyhigh
        WireMock-->>ClientStub: HTTP 200 (Success flights)
        ClientStub-->>Engine: ProviderResult (SUCCESS)
    and Airline 2: TransGlobal (Slow 2.5s)
        Engine->>ClientStub: fetchOffers() (TransGlobal)
        ClientStub->>WireMock: GET /api/v1/transglobal
        Note over ClientStub, WireMock: Wait... 2-second ceiling reached!
        Engine->>Fallback: createFallback(TimeoutException)
        Fallback-->>Engine: ProviderResult (TIMEOUT)
    and Airline 3: Falcon (HTTP 500)
        Engine->>ClientStub: fetchOffers() (Falcon)
        ClientStub->>WireMock: GET /api/v1/falcon
        WireMock-->>ClientStub: HTTP 500 Internal Error
        ClientStub-->>Engine: ProviderResult (FAILED_FALLBACK)
    end

    Note over Engine: [Gather Phase] Join all CompletableFuture tasks
    Engine-->>Orchestrator: List of ProviderResult objects
    deactivate Engine

    Orchestrator->>DB: Save individual ProviderResultEntity records
    Orchestrator->>Aggregator: aggregate(results)
    Aggregator-->>Orchestrator: AggregationResponse (Merged flights, Stats)
    Orchestrator->>DB: Update AggregationJob (Status: COMPLETED, resultsJson)

    Orchestrator->>Webhook: dispatchWebhook(jobId, webhookUrl, secret, response)
    deactivate Orchestrator
    activate Webhook
    Note over Webhook: Executes on dedicated background Virtual Thread
    Webhook->>Webhook: Calculate HMAC-SHA256 signature
    Webhook->>Client: POST /callback-url (X-Signature, JSON Response)
    Client-->>Webhook: HTTP 200 OK
    Webhook->>DB: Save WebhookDeliveryLog (Success: true)
    deactivate Webhook
```

---

## 💡 Core Backend Concepts Simplified

### 🚀 1. Project Loom: Virtual Threads vs. Platform Threads
* **The Analogy**: Imagine a restaurant. 
  * **Platform Threads**: Each waiter (thread) only serves one table at a time. If the customer is reading the menu (blocking I/O), the waiter stands there idle. If you have 100 tables, you need 100 waiters. This uses massive overhead (approx. 1MB memory per waiter).
  * **Virtual Threads (Loom)**: Waiters are "virtual." If a table is thinking, the waiter goes serve another table. When the customer is ready, a waiter instantly returns. You only need a few physical waiters (carrier threads) to coordinate thousands of virtual waiters (virtual threads), lowering memory usage to just a few kilobytes.
* **Code Implementation**: Confirmed in our [AsyncConfig](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/config/AsyncConfig.java#L14-L18) and [HttpClientConfig](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/config/HttpClientConfig.java#L14-L24):
  ```java
  Executors.newVirtualThreadPerTaskExecutor()
  ```

### 🔒 2. Webhook Security: SHA-256 HMAC & Timing Attacks
* **The Analogy**: When your friend sends you a package, they seal it with a wax stamp. If someone tampers with the package, the seal is broken. The HMAC is a digital wax stamp created using a shared secret.
* **Timing Attack Prevention**: 
  * If you compare signatures using standard `String.equals()`, the computer stops checking at the first character that doesn't match. An attacker can guess the signature character-by-character by measuring how long the CPU takes to reject it (fractions of a millisecond).
  * We use `MessageDigest.isEqual()` which performs a **constant-time comparison**. It always reads the entire byte array, meaning the check takes the exact same duration regardless of where the mistake is, eliminating timing leaks.

### 🧱 3. Transaction Boundaries (`@Transactional`)
* **The Analogy**: Ordering food and paying. Either both happen (you pay and get food), or neither happens (you get refunded and get no food).
* **Code Implementation**: Used in `AggregationOrchestrator`. Initial job submission commits a transaction to ensure the job is in the DB before threads start. The post-aggregation updates (saving provider statistics, final response json, status update) are wrapped in another transactional block so that if any database save fails, the entire transaction is rolled back, preventing corrupt/partial states.

---

## 📂 File-by-File Code Breakdown

Here is a detailed directory of every file in the backend source code:

---

### 📦 Config Package (`com.prathamcodes.scattermerge.config`)

#### 1. [AsyncConfig.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/config/AsyncConfig.java)
* **Purpose**: Activates Spring's `@Async` execution model and registers a virtual thread-backed thread executor.
* **Code Explanation**:
  * `@EnableAsync`: Instructs Spring Boot to scan the classpath for `@Async` annotations and intercept execution to run them on background threads.
  * `@Bean(name = "taskExecutor")`: Configures a thread pool executor. By returning `Executors.newVirtualThreadPerTaskExecutor()`, we replace standard pool thread queues with Java 25 Virtual Threads.
* **Analogous View**: This class installs an automatic delivery team. Instead of the cook (caller thread) delivering the meal, they delegate it to a virtual driver.

---

#### 2. [HttpClientConfig.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/config/HttpClientConfig.java)
* **Purpose**: Creates the centralized, performance-tuned HTTP client engine and the standard JSON mapper.
* **Code Explanation**:
  * `@Bean public HttpClient httpClient()`: Instantiates the Java standard HTTP client. It uses `.version(Version.HTTP_2)` to reuse TCP channels (multiplexing), sets a connection threshold limit (`connectTimeout`) of 5 seconds, and attaches the Virtual Thread executor to handle async response processing.
  * `@Bean public ObjectMapper objectMapper()`: Registers the Jackson JSON serializer. `.findAndRegisterModules()` automatically detects modules (like Java 8 Date Time fields) for correct date formatting.
* **Analogous View**: This is your restaurant's telephone center. It has multiplexed lines (HTTP/2) so one line can handle multiple conversations at the same time, and delegates call routing to virtual dispatchers.

---

#### 3. [JpaConfig.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/config/JpaConfig.java)
* **Purpose**: Activates Spring Data JPA Auditing.
* **Code Explanation**:
  * `@EnableJpaAuditing`: Automatically populates audit properties like `@CreatedDate` (`createdAt`) and `@LastModifiedDate` (`updatedAt`) inside database entities when records are saved or updated.
* **Analogous View**: An automatic timestamps logger. You don't have to manually write down when a user booked a room; the registry book writes down the exact time automatically.

---

#### 4. [ProviderConfig.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/config/ProviderConfig.java)
* **Purpose**: Instantiates the 5 flight provider connector beans with unique IDs, names, and endpoints.
* **Code Explanation**:
  * Exposes 5 separate `@Bean` definitions of type `ProviderConnector<FlightOffer>`: `skyHighConnector`, `oceanicConnector`, `transGlobalConnector`, `starFlightConnector`, and `falconConnector`.
  * Instantiates them as `AirlineProviderClient` configured with individual parameters (e.g. endpoint `/api/v1/skyhigh` for SkyHigh).
* **Analogous View**: A directory book containing the phone numbers and names of the 5 wholesale airline companies you buy tickets from.

---

#### 5. [WireMockConfig.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/config/WireMockConfig.java)
* **Purpose**: Boots up a mock server on port `9090` during local development (dev profile) and stubs standard API response endpoints.
* **Code Explanation**:
  * `@Profile("dev")`: Ensures this server only runs during local runs.
  * `@PostConstruct`: Triggers `start()` on `WireMockServer` when Spring initializes the bean.
  * `configureAirlineStubs()`: Defines the mock rules:
    * `/api/v1/skyhigh`: Success response with 150ms latency delay.
    * `/api/v1/transglobal`: Success response with a slow 2500ms delay.
    * `/api/v1/falcon`: Standard HTTP 500 error response.
* **Analogous View**: A flight simulator. It mimics real conditions (winds, storms, delay, engine failures) so pilots can practice landing safely before flying a real airplane.

---

### 📦 Controller Package (`com.prathamcodes.scattermerge.controller`)

#### 6. [AggregationController.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/controller/AggregationController.java)
* **Purpose**: Defines public-facing REST endpoints to submit search queries and poll aggregation states.
* **Code Explanation**:
  * `@PostMapping("/search")`: Ingests search filters (`AggregationRequest`) with `@Valid` input validation. Triggers `startAggregation` and returns an immediate response with status `202 Accepted` and the generated `jobId`.
  * `@GetMapping("/jobs/{jobId}")`: Checks the status of the job in the database. If results are complete (`resultsJson` != null), it uses Jackson to parse the string back into structured objects before returning them.
* **Analogous View**: The customer service counter. You fill in a form and they hand you a receipt token immediately so you don't stand in line. You can come back and show the token to check if your package is ready.

---

### 📦 Entity Package (`com.prathamcodes.scattermerge.entity`)

#### 7. [AggregationJob.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/entity/AggregationJob.java)
* **Purpose**: JPA Database entity mapping the historical search job records.
* **Code Explanation**:
  * Map columns for `jobId` (PrimaryKey), `status` (PROCESSING, COMPLETED, FAILED), search parameters (`origin`, `destination`, `departureDate`, `webhookUrl`), and a text column `resultsJson` storing the final aggregated payload.
* **Analogous View**: A single file folder in a cabinet containing all details of a search request and its final outcome.

---

#### 8. [ProviderResultEntity.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/entity/ProviderResultEntity.java)
* **Purpose**: JPA Database entity storing audit metrics of every third-party API query.
* **Code Explanation**:
  * Maps fields like `jobId`, `providerId`, `providerName`, request `status`, connection `latencyMs`, and the `errorMessage` (if any).
* **Analogous View**: A logbook recording how fast each runner was. E.g., "Runner SkyHigh completed in 150ms. Runner Falcon failed."

---

#### 9. [WebhookDeliveryLog.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/entity/WebhookDeliveryLog.java)
* **Purpose**: JPA Database entity storing webhook callback history.
* **Code Explanation**:
  * Maps properties: UUID primary key, associated `jobId`, client callback target `webhookUrl`, HTTP response `statusCode`, attempt boolean state `success`, delivery time `attemptTime`, and delivery duration in milliseconds (`deliveryDurationMs`).
* **Analogous View**: A delivery signature receipt. It records when the postman attempted to deliver the package to the client's home, whether they succeeded, and if they failed, the reason (e.g. client wasn't home / HTTP 404).

---

### 📦 DTO Models Package (`com.prathamcodes.scattermerge.model.dto`)

#### 10. [AggregationRequest.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/model/dto/AggregationRequest.java)
* **Purpose**: Immutable Java Record mapping request inputs.
* **Code Explanation**:
  * Declares validation annotations like `@NotBlank` and `@URL` (verifying format validity) on parameters: `origin`, `destination`, `departureDate`, `webhookUrl`, and `clientSecret`.
* **Analogous View**: A search paper form. It requires you to write down your origin, destination, date, and email address, and rejects the paper if any required line is blank.

---

#### 11. [AggregationResponse.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/model/dto/AggregationResponse.java)
* **Purpose**: Immutable Java Record representing the final response sent to webhooks or retrieved by status polling.
* **Code Explanation**:
  * Combines `jobId`, `searchSummary`, `totalExecutionTimeMs`, execution statistics (total queries, successes, fallbacks), and a generic list containing the combined offers (`providerResults`).
* **Analogous View**: The final flight catalog brochure created for the customer containing the summary list of sorted options.

---

#### 12. [FlightOffer.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/model/dto/FlightOffer.java)
* **Purpose**: Immutable Java Record mapping individual flight information returned by airlines.
* **Code Explanation**:
  * Maps flight criteria: `flightNumber`, `airline`, `origin`, `destination`, `departureTime`, `arrivalTime`, `price`, `currency`, and `flightDuration`.
* **Analogous View**: A single flight ticket voucher.

---

#### 13. [ProviderResult.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/model/dto/ProviderResult.java)
* **Purpose**: Immutable Java Record containing the response outcome of a single provider connector query.
* **Code Explanation**:
  * Stores provider details alongside list of flight offers `List<T> results` and outcome metadata (`status`, `latencyMs`, and `errorMessage`).
* **Analogous View**: The bag of flight options brought back by a single runner from a specific airline.

---

### 📦 Enums Package (`com.prathamcodes.scattermerge.model.enums`)

#### 14. [JobStatus.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/model/enums/JobStatus.java)
* **Purpose**: Defines execution state enums of search jobs.
* **Values**:
  * `SUBMITTED`: Request received.
  * `PROCESSING`: Parallel executors currently running.
  * `COMPLETED`: Gather phase complete.
  * `FAILED`: Internal system exception occurred.

---

#### 15. [ProviderStatus.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/model/enums/ProviderStatus.java)
* **Purpose**: Defines execution outcome states of individual provider connector queries.
* **Values**:
  * `SUCCESS`: Completed correctly.
  * `TIMEOUT`: Exceeded the 2-second time limit.
  * `FAILED_FALLBACK`: Returned an HTTP error code (e.g. 500) or experienced network loss.

---

### 📦 Repository Package (`com.prathamcodes.scattermerge.repository`)

#### 16. [AggregationJobRepository.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/repository/AggregationJobRepository.java)
* **Purpose**: Spring Data JPA database repository for managing `AggregationJob` entity CRUD operations.

#### 17. [ProviderResultEntityRepository.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/repository/ProviderResultEntityRepository.java)
* **Purpose**: Database repository managing `ProviderResultEntity` objects. Includes helper query `findByJobId(String jobId)`.

#### 18. [WebhookDeliveryLogRepository.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/repository/WebhookDeliveryLogRepository.java)
* **Purpose**: Database repository managing `WebhookDeliveryLog` persistent logs.

---

### 📦 Services Package (`com.prathamcodes.scattermerge.service`)

#### 19. [AggregationOrchestrator.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/service/AggregationOrchestrator.java)
* **Purpose**: Coordinates the entire workflow lifecycle of aggregation jobs.
* **Code Explanation**:
  * `startAggregation()` (Transactional): Generates job IDs, saves the job as `PROCESSING`, and immediately launches `processAggregationAsync(...)` on a background thread.
  * `processAggregationAsync()` (Async, Transactional):
    1. Executes fanning-out via `ScatterGatherEngine`.
    2. Maps and saves individual `ProviderResultEntity` results.
    3. Merges data using `ResultAggregator`.
    4. Updates database job status to `COMPLETED` and saves results JSON.
    5. Calls `WebhookDispatcherService` to deliver results.
* **Analogous View**: The Operations Manager. They assign the job ID, hire the workers, collect the results, store the file in the cabinet, and mail the package to the client.

---

#### 20. [ResultAggregator.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/service/ResultAggregator.java)
* **Purpose**: Compiles execution statistics and formats the unified flight list.
* **Code Explanation**:
  * `aggregate()`: Merges all offers, checks provider statuses to increment counts for successes vs failures, formats the summary string, and returns an `AggregationResponse<T>`.
* **Analogous View**: The Accountant. They check all receipts brought back by the runners, sum the total expenses, count how many runners succeeded, and write down a clean sheet summary.

---

#### 21. [ScatterGatherEngine.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/service/ScatterGatherEngine.java)
* **Purpose**: Coordinates concurrent queries to the 5 flight providers in parallel with time limits.
* **Code Explanation**:
  * Maps registered connectors to list of async tasks: `CompletableFuture.supplyAsync(..., virtualThreadExecutor)`.
  * `.orTimeout(2, TimeUnit.SECONDS)`: Truncates execution on any task exceeding 2 seconds.
  * `.exceptionally(ex -> fallbackFactory.createFallback(...))`: Catches connection exceptions or timeouts, triggers fallback empty lists, and returns the response.
  * `CompletableFuture.allOf(...).join()`: Blocks orchestrator thread until all futures complete or fallback results return.
* **Analogous View**: The Coordinator. They send 5 runners out at the exact same time. They look at their watch and wait. If any runner doesn't return in 2 seconds, they mark them as timed out and proceed with whatever results they have.

---

#### 22. [WebhookDispatcherService.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/service/WebhookDispatcherService.java)
* **Purpose**: Sends signed webhook callback payloads on background threads.
* **Code Explanation**:
  * `@Async("taskExecutor")`: Runs the delivery task on a virtual thread.
  * `HmacSecurityUtil.calculateHmac(...)`: Generates a secure HMAC-SHA256 signature header using a client secret.
  * Sends an HTTP POST with custom headers (`X-Signature` and `Content-Type`) and persists the attempt inside `WebhookDeliveryLogRepository`.
* **Analogous View**: The Dispatch Clerk. They seal the final envelope with a custom signature stamp, post it to the client's address, and write a log entry detailing if it was delivered or lost.

---

### 📦 Services Provider Sub-Package (`com.prathamcodes.scattermerge.service.provider`)

#### 23. [AirlineProviderClient.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/service/provider/AirlineProviderClient.java)
* **Purpose**: Reusable HTTP provider client connector making external API calls.
* **Code Explanation**:
  * `fetchOffers()`: Constructs URL queries. Sends an HTTP GET using `HttpClient`.
  * If response code is not 200 (e.g. Falcon returning 500 error), it yields `FAILED_FALLBACK`.
  * Deserializes JSON arrays to list of `FlightOffer` objects using Jackson's `ObjectMapper`.
* **Analogous View**: A single runner trained to go to a specific store, get the prices list from a clerk, write down errors if the store is closed, and translate the store currency format.

---

#### 24. [FallbackProviderFactory.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/service/provider/FallbackProviderFactory.java)
* **Purpose**: Construct safe placeholder responses when connector requests fail or time out.
* **Code Explanation**:
  * Unpacks exception root causes. Maps `TimeoutException` to `ProviderStatus.TIMEOUT` and standard exceptions to `ProviderStatus.FAILED_FALLBACK`.
  * Returns an empty list (`Collections.emptyList()`) to prevent NullPointerExceptions.
* **Analogous View**: A backup plan. If a runner gets stuck in traffic or loses the list, they report it back as an empty list with an explanation note rather than halting the company.

---

#### 25. [ProviderConnector.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/service/provider/ProviderConnector.java)
* **Purpose**: Generic interface contract that all third-party provider clients must implement.
* **Methods**: `getProviderId()`, `getProviderName()`, `fetchOffers(AggregationRequest request)`.
* **Analogous View**: The standard training checklist for all price-fetching runners. It ensures they all know how to report their ID, their company name, and return a result.

---

### 📦 Utilities Package (`com.prathamcodes.scattermerge.util`)

#### 26. [HmacSecurityUtil.java](file:///Volumes/PortableSSD/work/ScatterMerge/src/main/java/com/prathamcodes/scattermerge/util/HmacSecurityUtil.java)
* **Purpose**: Cryptographic helper library for calculating and validating signatures.
* **Code Explanation**:
  * `calculateHmac()`: Initializes `Mac` class with `HmacSHA256` algorithm and computes HMAC signatures.
  * `verifyHmac()`: Uses constant-time comparison `MessageDigest.isEqual(...)` to prevent timing attacks.
* **Analogous View**: The security lock vault. It seals packages with signatures and verifies stamps securely without leaving any clues for lockpickers.
