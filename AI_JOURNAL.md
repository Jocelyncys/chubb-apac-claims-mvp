# AI journal

| Request or decision | Outcome | Reason |
| --- | --- | --- |
| Build one end-to-end motor and property claims slice on Java, Kafka and Angular | Accepted | One process and one UI fit the sprint and demonstrate both roles. |
| Modular monolith with REST commands and Kafka projections | Accepted | Keep claim changes transactional while making the asynchronous boundary visible. |
| Local role switcher | Accepted with a security shortcut | Fixed demo identities are selected by a request header. Role and ownership checks run on the server, but anyone with local access can impersonate an identity. Use synthetic data only. |
| Show APAC liability exposure | Accepted with explicit currency groups | Sum open estimated amounts by market and currency. Cross-currency totals require an FX policy outside this sprint. |
| Keep Kafka simple | Use a single topic and a database outbox | Preserve claim-level ordering and avoid losing committed changes when Kafka is briefly unavailable. A single publisher instance is assumed. |
| Support extra information | Use text and an optional small text or PDF attachment | The slice exercises both submission paths without a document service. Files stay local and are served as downloads to authorized demo identities. |
| Explain the logic and workflow before verification | Accepted | The walkthrough and ADR show the REST transaction, allowed transitions, and eventual Kafka updates. |
| Concurrent and repeated commands | Lock the claim row and deduplicate Kafka consumption | A conflicting workflow command sees the current state. A repeated HTTP create can still produce another claim because correlation IDs are for tracing. |
| Keep document handling lightweight | Store only the latest attachment and check size and filename | The demo skips scanning and durable attachment history. Use synthetic files. |
| Separate development and full-stack data | Use different Compose projects for their Kafka brokers | Their independent H2 databases need independent Kafka consumer offsets and event histories. |
| First Compose startup hit an occupied port and a slow Kafka CLI health check | Publish the API on 18080 and probe Kafka's listener | The other local application keeps port 8080, and the browser walkthrough verifies Kafka beyond the TCP probe. |
| Verify the vertical slice | Ran five backend tests, a production Angular build, and a Playwright walkthrough on Compose | The browser confirmed attachment upload and download, role visibility, four timeline entries, and PHP open exposure returning from 94,621.25 to 94,500.00 after settlement. The running demo retains the synthetic settled claim. |
