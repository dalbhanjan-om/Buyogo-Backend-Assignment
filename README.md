# Factory Backend System

A Spring Boot backend system for receiving, storing, and analyzing machine events from a factory environment. This system handles event ingestion, deduplication, validation, and provides statistical queries for machine performance monitoring.

## Table of Contents

1. [Architecture](#architecture)
2. [Dedupe/Update Logic](#dedupeupdate-logic)
3. [Thread-Safety](#thread-safety)
4. [Data Model](#data-model)
5. [Performance Strategy](#performance-strategy)
6. [Edge Cases & Assumptions](#edge-cases--assumptions)
7. [Setup & Run Instructions](#setup--run-instructions)
8. [API Endpoints](#api-endpoints)
9. [What Would Be Improved](#what-would-be-improved)

## Architecture

The application follows a layered architecture pattern:

```
┌─────────────────┐
│   Controllers   │  REST API endpoints
├─────────────────┤
│    Services     │  Business logic, validation, deduplication
├─────────────────┤
│  Repositories   │  Data access layer (JPA)
├─────────────────┤
│     Model       │  Entity classes
└─────────────────┘
```

### Components

- **EventController**: Handles POST `/events/batch` for batch event ingestion
- **StatsController**: Handles GET `/stats` and GET `/stats/top-defect-lines` for querying statistics
- **EventService**: Core business logic including:
  - Event validation
  - Deduplication and update logic
  - Thread-safe batch processing
  - Statistical calculations
- **EventRepository**: JPA repository with custom queries for efficient data retrieval
- **Event Entity**: JPA entity representing machine events with indexed fields for performance

## Dedupe/Update Logic

### Payload Comparison

Events are deduplicated based on a **payload hash** calculated from:
- `eventId`
- `eventTime`
- `machineId`
- `durationMs`
- `defectCount`

The hash is computed using SHA-256 to ensure consistent comparison.

### Decision Flow

1. **Same eventId + Identical payload hash** → **Dedupe** (ignore, event already exists)
2. **Same eventId + Different payload hash** → **Check receivedTime**:
   - If new `receivedTime` > existing `receivedTime` → **Update** (replace existing event)
   - If new `receivedTime` ≤ existing `receivedTime` → **Ignore** (older update, keep existing)

### Implementation Details

- The `receivedTime` in the request payload is used only for comparison purposes
- When saving/updating, `receivedTime` is always set to the current server time (`Instant.now()`)
- This ensures we track when our service actually received the event, while using the client's `receivedTime` to determine update precedence

## Thread-Safety

The system ensures thread-safety through multiple mechanisms:

### 1. ReentrantReadWriteLock

The `EventService` uses a `ReentrantReadWriteLock` to coordinate concurrent access:
- **Write Lock**: Acquired during batch processing (`processBatch`) to ensure atomicity
- **Read Lock**: Acquired during statistics queries to allow concurrent reads while preventing writes

### 2. Database-Level Constraints

- The `eventId` field is indexed for fast lookups
- JPA transactions ensure ACID properties
- Database constraints prevent duplicate primary keys

### 3. Transactional Semantics

- `@Transactional` annotations ensure operations are atomic
- Batch processing is wrapped in a single transaction
- If any part of batch processing fails, the entire batch is rolled back

### 4. Concurrent Testing

The test suite includes a thread-safety test that:
- Spawns 10 concurrent threads
- Each thread processes 50 events
- Verifies no data corruption occurs
- Ensures all events are correctly stored

## Data Model

### Event Entity

```java
@Entity
@Table(name = "events", indexes = {
    @Index(name = "idx_event_id", columnList = "eventId"),
    @Index(name = "idx_machine_time", columnList = "machineId, eventTime"),
    @Index(name = "idx_event_time", columnList = "eventTime")
})
public class Event {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    private String eventId;           // Unique event identifier
    private Instant eventTime;        // When the event occurred (used for queries)
    private Instant receivedTime;     // When our service received it
    private String machineId;         // Machine identifier
    private Long durationMs;          // Duration in milliseconds
    private Integer defectCount;      // Number of defects (-1 = unknown)
    private String payloadHash;       // SHA-256 hash for deduplication
    private String factoryId;         // Extracted factory ID
    private String lineId;            // Extracted line ID
}
```

### Database Indexes

- **idx_event_id**: Fast lookup by eventId for deduplication
- **idx_machine_time**: Optimized for time-range queries by machine
- **idx_event_time**: General time-range queries

### Factory/Line ID Extraction

The system extracts `factoryId` and `lineId` from `machineId` using simple parsing:
- Format: `F01-L01-M-001` → factoryId: `F01`, lineId: `L01`
- Default: If format doesn't match, defaults to `F01` and `L01`

## Performance Strategy

### 1. Database Indexing

Strategic indexes on frequently queried fields:
- `eventId` for deduplication lookups
- Composite index on `(machineId, eventTime)` for stats queries
- `eventTime` for time-range filtering

### 2. Batch Processing

- Events are processed in a single transaction
- Bulk database operations reduce round-trips
- Write lock ensures no contention during batch processing

### 3. Efficient Queries

- Custom JPA queries use aggregation functions (`SUM`, `COUNT`) at database level
- Reduces data transfer and processing overhead
- Queries are optimized for time-range filtering

### 4. In-Memory Hashing

- Payload hash calculation is done in-memory (SHA-256)
- No database lookups needed for hash comparison
- Fast comparison for deduplication

### 5. Connection Pooling

- HikariCP connection pool configured for optimal performance
- Maximum pool size: 10 connections
- Minimum idle: 5 connections

### Performance Target

- **Requirement**: Process 1000 events in < 1 second
- **Achievement**: See BENCHMARK.md for measured results

## Edge Cases & Assumptions

### Validation Rules

1. **Duration Validation**:
   - `durationMs` must be ≥ 0
   - `durationMs` must be ≤ 6 hours (21,600,000 ms)
   - Rejected with reason: `INVALID_DURATION`

2. **Event Time Validation**:
   - `eventTime` cannot be > 15 minutes in the future
   - Rejected with reason: `FUTURE_EVENT_TIME`

3. **Required Fields**:
   - `eventId`, `machineId`, `eventTime`, `durationMs`, `defectCount` are required
   - Rejected with reason: `MISSING_REQUIRED_FIELD`

### Special Defect Rule

- `defectCount = -1` means "unknown"
- These events are **stored** but **ignored** in defect calculations
- Used in `sumDefectsByMachineIdAndTimeRange` query with condition: `defectCount >= 0`

### Query Boundaries

- **Start time**: **Inclusive** (`eventTime >= start`)
- **End time**: **Exclusive** (`eventTime < end`)
- This ensures no overlap between consecutive time windows

### Status Calculation

- **Healthy**: `avgDefectRate < 2.0` defects/hour
- **Warning**: `avgDefectRate >= 2.0` defects/hour
- Calculation: `defectsCount / windowHours` (windowHours = duration in seconds / 3600.0)

### Tradeoffs

1. **Write Lock During Batch Processing**:
   - **Tradeoff**: Serializes all batch writes
   - **Benefit**: Ensures data consistency and prevents race conditions
   - **Impact**: Slight performance cost, but necessary for correctness

2. **Payload Hash Storage**:
   - **Tradeoff**: Additional storage overhead
   - **Benefit**: Fast deduplication comparison without full payload comparison

3. **Factory/Line ID Extraction**:
   - **Assumption**: Simple parsing based on `-` delimiter
   - **Limitation**: May not work for all machineId formats
   - **Future**: Could be made configurable or use regex patterns

## Setup & Run Instructions

### Prerequisites

- Java 17 or higher
- Maven 3.6+
- MySQL 8.0+ (for production) or H2 (for testing)

### Database Setup

1. **MySQL (Production)**:
   ```sql
   CREATE DATABASE factory;
   ```
   Update `application.properties` with your MySQL credentials.

2. **H2 (Testing)**:
   - Automatically configured for tests
   - In-memory database, no setup required

### Build & Run

1. **Clone/Navigate to project directory**:
   ```bash
   cd Factory
   ```

2. **Build the project**:
   ```bash
   mvn clean install
   ```

3. **Run the application**:
   ```bash
   mvn spring-boot:run
   ```

   Or run the JAR:
   ```bash
   java -jar target/Factory-0.0.1-SNAPSHOT.jar
   ```

4. **Run tests**:
   ```bash
   mvn test
   ```

### Configuration

Edit `src/main/resources/application.properties`:

```properties
# Database
spring.datasource.url=jdbc:mysql://localhost:3306/factory
spring.datasource.username=your_username
spring.datasource.password=your_password

# JPA
spring.jpa.hibernate.ddl-auto=update
spring.jpa.show-sql=true
```

## API Endpoints

### 1. Batch Event Ingestion

**POST** `/events/batch`

**Request Body**:
```json
[
  {
    "eventId": "E-1",
    "eventTime": "2026-01-15T10:12:03.123Z",
    "receivedTime": "2026-01-15T10:12:04.500Z",
    "machineId": "M-001",
    "durationMs": 1000,
    "defectCount": 0
  }
]
```

**Response**:
```json
{
  "accepted": 950,
  "deduped": 30,
  "updated": 10,
  "rejected": 10,
  "rejections": [
    {"eventId": "E-99", "reason": "INVALID_DURATION"}
  ]
}
```

### 2. Get Statistics

**GET** `/stats?machineId=M-001&start=2026-01-15T00:00:00Z&end=2026-01-15T06:00:00Z`

**Response**:
```json
{
  "machineId": "M-001",
  "start": "2026-01-15T00:00:00Z",
  "end": "2026-01-15T06:00:00Z",
  "eventsCount": 1200,
  "defectsCount": 6,
  "avgDefectRate": 2.1,
  "status": "Warning"
}
```

### 3. Top Defect Lines

**GET** `/stats/top-defect-lines?factoryId=F01&from=2026-01-15T00:00:00Z&to=2026-01-15T23:59:59Z&limit=10`

**Response**:
```json
[
  {
    "lineId": "L01",
    "totalDefects": 150,
    "eventCount": 500,
    "defectsPercent": 30.0
  }
]
```

## What Would Be Improved

Given more time, the following improvements would be made:

### 1. **Caching Layer**
   - Implement Redis or Caffeine cache for frequently accessed statistics
   - Cache time-window queries to reduce database load
   - TTL-based invalidation when new events arrive

### 2. **Asynchronous Processing**
   - Use message queue (RabbitMQ/Kafka) for event ingestion
   - Decouple ingestion from processing
   - Enable horizontal scaling

### 3. **Database Optimization**
   - Partition events table by time (monthly/quarterly)
   - Archive old events to separate tables
   - Implement read replicas for statistics queries

### 4. **Enhanced Monitoring**
   - Add metrics (Micrometer/Prometheus)
   - Track ingestion rate, processing time, error rates
   - Alert on performance degradation

### 5. **Better Factory/Line ID Extraction**
   - Configurable parsing rules
   - Support for multiple machineId formats
   - Validation of extracted IDs

### 6. **API Improvements**
   - Pagination for large result sets
   - Filtering and sorting options
   - GraphQL endpoint for flexible queries

### 7. **Error Handling**
   - Retry mechanism for transient failures
   - Dead letter queue for failed events
   - Comprehensive error logging and alerting

### 8. **Testing**
   - Load testing with JMeter/Gatling
   - Chaos engineering tests
   - Integration tests with real database

### 9. **Documentation**
   - OpenAPI/Swagger documentation
   - API versioning strategy
   - Deployment guides

### 10. **Security**
   - Authentication/Authorization (JWT/OAuth2)
   - Rate limiting
   - Input sanitization and validation

---

## License

This project is created for internship application purposes.

