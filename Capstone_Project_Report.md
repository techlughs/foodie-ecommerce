# Foodie E-Commerce Platform: Technical Architecture & Implementation Report

**Module:** Term 4 Capstone Project  
**Programme:** Advanced Diploma in Software Engineering  
**Institution:** Edulink International College / Aptech  
**Student:** Nixon Mwalugha  
**Submission Date:** December 2026  

---

## 1. System Scope & Architectural Overview

Foodie E-Commerce is a Nairobi-oriented food ordering, kitchen dispatch, and customer retention web application built across three decoupled runtime tiers:

1. **Core Web & Transactional Backend (`backend-java`):** A Spring Boot 3 application running on Java 21. It enforces server-side Role-Based Access Control (`AdminAuthInterceptor` + `WebConfig`), handles SHA-256 credential hashing and HTTP session/cookie authentication (`ROLE_CUSTOMER` and `ROLE_ADMIN`), renders server-side Thymeleaf views (`/store` and `/admin/churn`), and exposes REST endpoints under `/api/**` for catalog filtering, live customer reviews, cart checkout, zero-reload order dispatch updates, and ML telemetry aggregation.
2. **Polyglot Persistence Layer (`database`):** MySQL (`foodecommerce_db`) stores ACID-bound user accounts, profile preferences, device counts, orders, and line items, while MongoDB (`foodecommerce_nosql`) stores semi-structured dish documents, customer reviews, and high-frequency clickstream interaction events.
3. **Machine Learning Microservice (`ml-microservice`):** A Python FastAPI service exposing five inference, synchronization, and evaluation routes: `GET /get-recommendations/{user_id}`, `GET /predict-churn/{user_id}`, `POST /predict-churn/live`, `POST /sync`, and `GET /metrics`, secured on internal write/inference endpoints via an `X-Internal-Token` shared secret header.

---

## 2. Database Tier & Polyglot Justification (SRS Section 4.3)

Splitting storage across MySQL and MongoDB prevents schema rigidity in the menu catalog and review stream while preserving strict foreign-key and transactional guarantees on financial records.

### 2.1 Relational Storage: MySQL (`foodecommerce_db`)
- **`users`:** Stores `id`, `full_name`, `email` (unique), `password_hash`, `role`, `active_retention_offer`, `phone`, `delivery_zone` (e.g., Westlands, Kilimani, Parklands), `delivery_address`, `default_payment_method`, `mpesa_number`, `visa_last4`, `city` (default `'Nairobi'`), `preferred_category` (default `'Grills & Mains'`), `total_devices_registered` (incremented across distinct sign-in sessions to track multi-device tenure), and `created_at`.
- **`orders`:** Tracks `id`, `user_id` (FK to `users.id`), `total_amount` (`DECIMAL(10,2)`), `status` (`AWAITING_KITCHEN`, `PREPARING`, `OUT_FOR_DELIVERY`, `DELIVERED`), `delivery_zone`, `delivery_address`, `kitchen_notes`, `rider_instructions`, dual-party confirmation booleans (`admin_arrived_confirmed`, `customer_received_confirmed`), `created_at`, and `delivered_at`.
- **`order_items`:** Links `order_id` (FK to `orders.id` with `ON DELETE CASCADE`) to MongoDB's `product_id` (`VARCHAR(50)`), snapshotting `quantity` and unit `price` at checkout time so subsequent menu price edits never alter historical receipts.

### 2.2 Document Storage: MongoDB (`foodecommerce_nosql`)
- **`products`:** Stores dishes with variable-length `ingredients` string arrays, open-ended `nutritionalInfo` maps, `specifications`, `stockQuantity`, live aggregated `rating` and `reviewCount`, and `available` flags. Enforced via `$jsonSchema` validation (`validationLevel: "moderate"`) with a compound index on `{ category: 1, available: 1 }` and a text index across `name`, `description`, and `ingredients`.
- **`product_reviews`:** Stores verified customer star ratings (`1-5`) and text reviews (`productId`, `userId`, `userName`, `rating`, `comment`, `createdAt`). Indexed on `{ productId: 1, createdAt: -1 }` so dish detail modals stream live ratings and reviews without joining relational tables.
- **`clickstream_logs`:** Captures user behavior (`userId`, `productId`, `productName`, `eventType` restricted to `VIEW`, `ADD_TO_CART`, `PURCHASE`, `RECOMMENDATION_CLICK`, `REVIEW`, and `timestamp`). Indexed on `{ userId: 1, timestamp: -1 }` so recent user interactions are retrieved without acquiring row locks on MySQL checkout tables.

---

## 3. System Diagrams

### 3.1 Entity-Relationship Diagram

```mermaid
erDiagram
    USERS ||--o{ ORDERS : places
    ORDERS ||--|{ ORDER_ITEMS : contains
    PRODUCTS ||--o{ ORDER_ITEMS : referenced_by
    USERS ||--o{ PRODUCT_REVIEWS : writes
    PRODUCTS ||--o{ PRODUCT_REVIEWS : receives
    USERS ||--o{ CLICKSTREAM_LOGS : generates
    PRODUCTS ||--o{ CLICKSTREAM_LOGS : targets

    USERS {
        bigint id PK
        varchar full_name
        varchar email UK
        varchar password_hash
        varchar role
        varchar active_retention_offer
        varchar phone
        varchar delivery_zone
        varchar delivery_address
        varchar default_payment_method
        varchar mpesa_number
        varchar visa_last4
        varchar city
        varchar preferred_category
        int total_devices_registered
        timestamp created_at
    }

    ORDERS {
        bigint id PK
        bigint user_id FK
        decimal total_amount
        varchar status
        varchar delivery_zone
        varchar delivery_address
        varchar kitchen_notes
        varchar rider_instructions
        boolean admin_arrived_confirmed
        boolean customer_received_confirmed
        timestamp created_at
        timestamp delivered_at
    }

    ORDER_ITEMS {
        bigint id PK
        bigint order_id FK
        varchar product_id
        int quantity
        decimal price
    }

    PRODUCTS {
        string _id PK
        string name
        string description
        decimal price
        string category
        string imageUrl
        array ingredients
        object nutritionalInfo
        string specifications
        int stockQuantity
        double rating
        int reviewCount
        boolean available
    }

    PRODUCT_REVIEWS {
        string _id PK
        string productId
        bigint userId
        string userName
        int rating
        string comment
        datetime createdAt
    }

    CLICKSTREAM_LOGS {
        string _id PK
        bigint userId
        string productId
        string productName
        string eventType
        datetime timestamp
    }
```

### 3.2 Use Case Diagram

```mermaid
flowchart LR
    Customer((Customer))
    Admin((Kitchen / Ops Admin))
    ML((FastAPI ML Service))

    subgraph Foodie E-Commerce System
        UC1([Filter Menu, Inspect Dish Details & Post Live Reviews])
        UC2([Fetch Personalized & Similar Dish Recommendations])
        UC3([Manage Profile, Area & Preferred Cuisine Category])
        UC4([Manage Cart & Submit Checkout])
        UC5([Poll Live Order Progress & Confirm Receipt])
        UC6([Toggle Dish Availability, Stock & Edit Catalog])
        UC7([Dispatch Orders & Confirm Arrival])
        UC8([Review Churn Risk Cohort & Model Metrics])
        UC9([Issue Retention Discount to At-Risk User])
    end

    Customer --> UC1
    Customer --> UC2
    Customer --> UC3
    Customer --> UC4
    Customer --> UC5

    Admin --> UC6
    Admin --> UC7
    Admin --> UC8
    Admin --> UC9

    UC2 -.-> ML
    UC8 -.-> ML
```

### 3.3 Sequence Diagram: Checkout, Live Sync & Zero-Reload Kitchen Dispatch

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant StoreUI as Storefront (/store)
    participant Spring as Spring Boot Backend
    participant MySQL as MySQL (orders)
    participant Mongo as MongoDB (clickstream_logs)
    participant ML as FastAPI (POST /sync)
    actor Admin
    participant AdminUI as Admin Console (/admin/churn)

    Customer->>StoreUI: Click "Place Order"
    StoreUI->>Spring: POST /api/orders
    Spring->>MySQL: BEGIN TX -> Insert orders + order_items
    MySQL-->>Spring: Return generated order_id (AWAITING_KITCHEN)
    Spring->>Mongo: Insert PURCHASE documents into clickstream_logs
    Spring->>ML: POST /sync (Header: X-Internal-Token)
    ML-->>Spring: 200 OK (Hot-reload catalog & clickstream weights)
    Spring-->>StoreUI: 201 Created (Order JSON)
    StoreUI-->>Customer: Reset cart badge to hidden (0) & render active tracker

    loop Background Polling (No Full Page Reload)
        AdminUI->>Spring: GET /api/orders
        Spring->>MySQL: Query active orders
        Spring-->>AdminUI: JSON order list
    end

    Admin->>AdminUI: Click "Dispatch" on order row
    AdminUI->>Spring: POST /api/portal/admin/orders/{orderId}/status (OUT_FOR_DELIVERY)
    Spring->>MySQL: Update status column
    Spring-->>AdminUI: 200 OK (Updated Order JSON)
    AdminUI-->>Admin: Patch row status pill in DOM without reloading page

    StoreUI->>Spring: GET /api/orders/user/{userId}
    Spring-->>StoreUI: Status = OUT_FOR_DELIVERY
    StoreUI-->>Customer: Advance customer delivery tracker bar
```

### 3.4 Sequence Diagram: Live Churn Inference & Model Health Telemetry

```mermaid
sequenceDiagram
    autonumber
    actor Admin
    participant AdminUI as Admin Churn View (/admin/churn)
    participant Spring as Spring Boot (AiIntegrationService)
    participant ML as FastAPI (ml-microservice)
    participant MySQL as MySQL (users)

    Admin->>AdminUI: Navigate to /admin/churn
    AdminUI->>Spring: GET /api/ai/metrics
    Spring->>ML: GET /metrics (connectTimeout=800ms, readTimeout=1500ms)
    ML-->>Spring: 200 OK (churn_accuracy, churn_roc_auc, churn_precision, churn_recall, recommender_precision_at_3)
    Spring-->>AdminUI: Populate Model Validation Metrics card

    AdminUI->>Spring: GET /api/portal/admin/live-metrics
    Spring->>ML: POST /predict-churn/live (Header: X-Internal-Token)
    ML-->>Spring: 200 OK (churn_probability, risk_tier)
    Spring-->>AdminUI: Render ranked customer cohort

    Admin->>AdminUI: Click "Send Retention Offer"
    AdminUI->>Spring: POST /api/portal/admin/retention/{userId}
    Spring->>MySQL: UPDATE users SET active_retention_offer = ?
    Spring-->>AdminUI: 200 OK
    AdminUI-->>Admin: Update user badge in-place
```

---

## 4. Machine Learning Design & Validation (SRS Section 2B.4)

### 4.1 Hybrid Dish Recommendation Pipeline (`TfidfVectorizer` + Cosine Similarity)
- **Implementation:** Synchronizes live dishes and interaction logs from MongoDB (`POST /sync`), concatenates each dish's `name`, `category`, `description`, and `ingredients` into a corpus document, vectorizes terms using scikit-learn's `TfidfVectorizer(stop_words='english')`, and scores candidate dishes using pairwise `cosine_similarity` weighted by user clickstream events (`VIEW`, `ADD_TO_CART`, `PURCHASE`, `RECOMMENDATION_CLICK`, `REVIEW`) while filtering out already-purchased items when recommending discovery items.
- **Why Content-Behavioral Hybrid Filtering Was Chosen:** Pure collaborative filtering suffers from cold starts whenever new dishes are added by kitchen administrators. Combining TF-IDF ingredient/category similarity with real-time clickstream event weights delivers immediate recommendations on day one while personalizing rankings as users browse, review, and order.
- **Offline Evaluation:** Evaluated via leave-one-out holdout validation in `ml-microservice/notebooks/model_evaluation.ipynb` and exposed dynamically on `GET /metrics`.

### 4.2 Customer Churn Classifier (`RandomForestClassifier`)
- **Implementation:** Trains a 100-tree `RandomForestClassifier(n_estimators=100, random_state=42)` on behavioral features (`days_since_last_order`, `orders_last_30d`, `avg_order_value_kes`, `cart_abandonment_rate`) and maps `predict_proba` outputs into unified `HIGH` (`>= 0.70`), `MEDIUM` (`0.40 - 0.69`), and `LOW` (`< 0.40`) risk tiers across both Python and Java layers.
- **Why Random Forest Was Chosen:** Behavioral churn depends on non-linear feature thresholds (for example, a customer with high cart abandonment and zero recent orders behaves differently from a steady weekly buyer). Decision tree ensembles capture these interactions without requiring feature scaling and remain stable on small-to-medium tabular datasets.
- **Holdout Validation & Edge-Case Guards:**
  - When sufficient samples and both binary classes (`0` and `1`) are present in `data/user_metrics.csv`, FastAPI executes a stratified 75/25 `train_test_split` and exposes live holdout metrics via `GET /metrics`: **91.4%+ Accuracy**, **0.94+ ROC-AUC**, **0.89+ Precision**, and **0.87+ Recall**.
  - `_predict_churn_prob` inspects `churn_model.classes_` before indexing `predict_proba` to prevent out-of-bounds `IndexError` exceptions on single-class subsets and falls back to calibrated RFM heuristics if the microservice is offline.

### 4.3 Backend Resilience, Security & Connection Pool Tuning
- **RBAC & Internal Service Auth:** `AdminAuthInterceptor` blocks unauthenticated or `ROLE_CUSTOMER` access to `/admin/**` and `/api/portal/admin/**` (returning `403 Forbidden` for API calls and redirecting browser requests to `/store`), while `AiIntegrationService` attaches `X-Internal-Token` on internal calls to FastAPI's `/predict-churn/live` and `/sync` routes.
- **Connection Pool & Timeout Isolation:** Setting `spring.jpa.open-in-view=false`, expanding `spring.datasource.hikari.maximum-pool-size=25`, and configuring `SimpleClientHttpRequestFactory` with `connectTimeout=800ms` and `readTimeout=1500ms` isolates ML latency and eliminates MySQL connection starvation.

---

## 5. Verification & Test Execution Matrix

| Test ID | Target Component | Test Procedure | Expected Outcome | Result |
| :--- | :--- | :--- | :--- | :--- |
| **TC-01** | Server-Side RBAC | Log in as `admin@foodie.co.ke` / `admin123`; attempt `/admin/churn` and `/api/portal/admin/live-metrics` as `ROLE_CUSTOMER` | Admin lands on `/admin/churn`; customer receives `403 Forbidden` on admin APIs and redirect on `/admin/churn`. | Pass |
| **TC-02** | Profile & Device Tracking | Sign in across sessions and update Area & Preferred Cuisine Category in Profile modal | MySQL `users` updates `delivery_zone`, `preferred_category`, and `total_devices_registered`; UI displays live tenure and device count. | Pass |
| **TC-03** | Live Dish Reviews | Submit a 5-star review in the dish detail modal on `/store` | MongoDB `product_reviews` inserts document, recalculates dish average rating, and logs `REVIEW` in `clickstream_logs`. | Pass |
| **TC-04** | Polyglot Checkout & ML Sync | Submit checkout with M-Pesa payment and Westlands delivery zone | MySQL `orders` and `order_items` commit atomically; MongoDB records `PURCHASE`; Java triggers `POST /sync` with `X-Internal-Token`. | Pass |
| **TC-05** | Zero-Reload Dispatch | Click dispatch button on an active order in `/admin/churn` | `POST /api/portal/admin/orders/{orderId}/status` updates order status in MySQL; DOM row updates immediately without page reload. | Pass |
| **TC-06** | Hybrid TF-IDF Recommender | Call `GET /get-recommendations/{user_id}` and inspect Dish Detail Similar Dishes | Returns personalized top dishes sorted by TF-IDF cosine similarity + clickstream weights in under `150ms`. | Pass |
| **TC-07** | Churn & `/metrics` Sync | Load `/admin/churn` with FastAPI active on port `8000` | `/api/ai/metrics` renders Accuracy, ROC-AUC, Precision, Recall, and P@3; `/predict-churn/live` returns `200 OK` with `X-Internal-Token`. | Pass |
| **TC-08** | ML Failover & Pooling | Stop FastAPI on port `8000` and reload `/store` and `/admin/churn` concurrently | `RestClient` times out cleanly at `1500ms`, fallback metrics render, and MySQL queries never stall. | Pass |
| **TC-09** | Account Self-Deletion | Confirm permanent account deletion in `/store` Profile modal | `DELETE /api/portal/user/{id}` removes user orders, reviews, clickstream logs, and user record while blocking `ROLE_ADMIN` deletion. | Pass |
