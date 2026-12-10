# Foodie — Full-Stack Nairobi Food Delivery & ML Retention Platform

Full-stack food ordering storefront, kitchen dispatch portal, and machine learning service built with Spring Boot 4.1.2 (Java 21), Thymeleaf, MySQL, MongoDB, and Python (FastAPI + scikit-learn). The platform models a Nairobi kitchen delivery service with polyglot persistence, live customer reviews, personalized recommendations, real-time order tracking, automated retention offers, and role-based access control.

![Foodie Storefront](docs/screenshots/storefront-main.png)

---

## Why I Built This

Most student e-commerce projects stop at basic CRUD forms backed by a single database. I wanted to engineer a system that mirrors how real food-delivery platforms operate under the hood:

- **Choosing the right database for each workload:** Transactional customer accounts, orders, and line items require strict relational integrity in **MySQL**, while variable dish attributes, nested customer reviews, and high-frequency behavioral clickstream events fit naturally in **MongoDB**.
- **Closing the loop between user behavior and kitchen operations:** Instead of treating machine learning as a static notebook, I built a standalone **FastAPI + scikit-learn** microservice that ingests live clickstream events (`VIEW`, `ADD_TO_CART`, `PURCHASE`, `RECOMMENDATION_CLICK`) to serve personalized dish rankings and flag high-churn customers (`HIGH >= 0.70`, `MEDIUM >= 0.40`) so kitchen admins can dispatch targeted retention offers before a customer drops off.
- **Security and data isolation:** Enforced session-based role-based access control (`ROLE_ADMIN`) on kitchen dispatch routes and user-scoped order ownership checks across API endpoints.

---

## Tech Stack

| Layer | Technologies |
|---|---|
| **Core Backend** | Java 21, Spring Boot 4.1.2, Spring Data JPA, Spring Data MongoDB, Spring WebMVC, Thymeleaf |
| **ML Microservice** | Python 3.11+, FastAPI, Uvicorn, scikit-learn (`TfidfVectorizer`, `RandomForestClassifier`), pandas, NumPy, joblib |
| **Databases** | MySQL 8.0+ (transactional users, orders, order items), MongoDB / Atlas (dish catalog, reviews, clickstream logs) |
| **Security & Auth** | Session-based RBAC (`AdminAuthInterceptor`), SHA-256 credential hashing, `X-Internal-Token` service-to-service auth |
| **Build & Tooling** | Maven (`mvnw`), Git, Figma (UI wireframes) |

---

## Product Walkthrough

### Customer Storefront & Personalized Recommendations
| Storefront & Dish Browsing | ML Recommendation Carousel |
|---|---|
| ![Product Browsing](docs/screenshots/product-browsing.png) | ![Recommendation Carousel](docs/screenshots/recommendation-carousel.png) |

| Cart & Retention Checkout | Live Order History Tracking |
|---|---|
| ![Cart](docs/screenshots/cart-checkout.png) | ![Order History](docs/screenshots/order-history.png) |

### Kitchen Dispatch & Admin Analytics Studio
| Live Revenue & Order Dispatch | Customer Churn Risk & Retention Triggers |
|---|---|
| ![Admin Dashboard](docs/screenshots/admin-dashboard.png) | ![Admin Churn Risk](docs/screenshots/admin-churn-risk.png) |

| Menu Catalog Management | ML Model Validation & Clickstream Telemetry |
|---|---|
| ![Admin Catalog](docs/screenshots/admin-catalog.png) | ![Admin Model Metrics](docs/screenshots/admin-model-metrics.png) |
---

## Architecture Overview

The system is split into two services communicating over REST:

1. **Core Web Application (`backend-java`)**
   - Built with Spring Boot 4.1.2 and Java 21, serving server-rendered Thymeleaf views (`index.html`, `admin.html`) and JSON REST endpoints (`/api/**`).
   - **Role-Based Access Control**: `AdminAuthInterceptor` and `WebConfig` enforce `ROLE_ADMIN` authorization across `/admin/**` and `/api/portal/admin/**`.
   - **MySQL (`foodecommerce_db`)**: Stores transactional records—users (including city, preferred cuisine category, and registered device counts), orders, and order line items—via Spring Data JPA.
   - **MongoDB (`foodecommerce_nosql`)**: Stores the dynamic dish catalog (`products`), live customer ratings and reviews (`product_reviews`), and behavioral telemetry (`clickstream_logs`) via Spring Data MongoDB.
   - **Automatic Data Seeding**: `DataSeeder` initializes the default admin account (`admin@foodie.co.ke`) and populates the initial Nairobi dish catalog on startup if the catalog is empty.

2. **AI & Analytics Microservice (`ml-microservice`)**
   - Built with FastAPI, pandas, and scikit-learn, running on port `8000`, with `X-Internal-Token` header authentication on internal inference and catalog-sync routes.
   - **Hybrid Content-Behavioral Dish Recommender**: Uses `TfidfVectorizer` and cosine similarity over dish names, categories, descriptions, and ingredients combined with live MongoDB clickstream weights (`VIEW`, `ADD_TO_CART`, `PURCHASE`, `RECOMMENDATION_CLICK`, `REVIEW`) to return personalized meal suggestions and similar dishes.
   - **Customer Churn Predictor**: Uses a `RandomForestClassifier` trained on order recency (`days_since_last_order`), 30-day order frequency (`orders_last_30d`), average order value (`avg_order_value_kes`), and cart abandonment rate (`cart_abandonment_rate`) to score churn risk (`HIGH >= 0.70`, `MEDIUM >= 0.40`, `LOW < 0.40`) and trigger checkout retention incentives.

---

## Project Structure

```text
foodie-ecommerce/
├── backend-java/
│   ├── src/main/java/com/foodie/ecommerce/
│   │   ├── config/          # AdminAuthInterceptor, DataSeeder, and WebConfig
│   │   ├── controller/      # StorefrontController, PortalApiController, ProductController, OrderController, AiController
│   │   ├── dto/             # Request and ML prediction response payloads
│   │   ├── model/           # JPA entities (User, Order, OrderItem) & Mongo documents (Product, ProductReview, ClickstreamLog)
│   │   ├── repository/      # Spring Data JPA and MongoDB repositories
│   │   └── service/         # AdminAnalyticsService & AiIntegrationService (timeout-guarded, token-authenticated REST bridge)
│   ├── src/main/resources/
│   │   ├── templates/       # index.html (customer storefront) & admin.html (kitchen/admin studio)
│   │   └── application.properties.example
│   └── pom.xml
├── database/
│   ├── schema.sql           # MySQL DDL table definitions
│   └── mongodb_schema.js    # MongoDB $jsonSchema validators and collection indexes
├── docs/
│   └── screenshots/         # UI & admin walkthrough captures
├── ml-microservice/
│   ├── data/                # Clickstream and user metrics datasets
│   ├── models/              # Serialized joblib models (recommender.joblib, churn_rf.joblib)
│   ├── notebooks/           # Jupyter notebook (model_evaluation.ipynb) for model training & holdout metrics
│   ├── app.py               # FastAPI server, live MongoDB sync, validation metrics, and inference routes
│   ├── generate_data.py     # Synthetic dataset generator
│   └── requirements.txt
├── Capstone_Project_Report.md
└── README.md
```

---

## Prerequisites

- **Java Development Kit (JDK) 21**
- **Maven 3.9+** (or the included `./mvnw` / `mvnw.cmd` wrapper)
- **MySQL 8.0+** running locally on port `3306`
- **MongoDB** (local instance or MongoDB Atlas cluster URI)
- **Python 3.11+**

---

## Setup & Running Locally

### 1. Start the Python ML Microservice

```bash
cd ml-microservice
python -m venv venv

# Windows (PowerShell)
.\venv\Scripts\Activate.ps1
# macOS / Linux
source venv/bin/activate

pip install -r requirements.txt
uvicorn app:app --host 0.0.0.0 --port 8000 --reload
```

The FastAPI service runs at `http://localhost:8000` (interactive API docs at `http://localhost:8000/docs`).

### 2. Configure the Spring Boot Backend

Copy the example properties file and add your local MySQL and MongoDB credentials:

```bash
cd backend-java/src/main/resources
cp application.properties.example application.properties
```

Update `application.properties`:

```properties
server.port=8080

spring.datasource.url=jdbc:mysql://localhost:3306/foodecommerce_db?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true
spring.datasource.username=YOUR_MYSQL_USERNAME
spring.datasource.password=YOUR_MYSQL_PASSWORD

spring.data.mongodb.uri=mongodb+srv://YOUR_MONGO_USER:YOUR_MONGO_PASSWORD@YOUR_CLUSTER.mongodb.net/foodecommerce_nosql?retryWrites=true&w=majority

ml.service.url=http://localhost:8000
ml.service.token=foodie-internal-ml-key-2026
```

Initialize the relational tables with `database/schema.sql` and apply MongoDB collection validators using `database/mongodb_schema.js`.

### 3. Run the Spring Boot Application

```bash
cd backend-java
./mvnw spring-boot:run
```

On Windows PowerShell, use `.\mvnw.cmd spring-boot:run`.

---

## Application Routes & Demo Credentials

- **Customer Storefront**: `http://localhost:8080/store` (root `/` redirects here)
  - Supports guest browsing, catalog filtering by category/price/tags, dish detail modals with live customer reviews and similar dishes, tray management, account registration/sign-in, profile & device tracking (tenure, signed-in devices, Nairobi area, preferred cuisine category), live order stage tracking, and automatic churn-prevention offers at checkout.
- **Kitchen & Admin Studio**: `http://localhost:8080/admin/churn`
  - **Admin Email**: `admin@foodie.co.ke`
  - **Admin Password**: `admin123`
  - Provides live order dispatch controls (`Accept Order`, `Dispatch Rider`, `Mark Delivered`), KPI monitoring, dish catalog CRUD with image uploads, churn risk scoring (`HIGH`, `MEDIUM`, `LOW`) with retention discount triggers, model validation metrics, and recent clickstream activity logs.

---

## Key API Endpoints

### Spring Boot (`http://localhost:8080`)
- `GET /store` — Customer storefront page
- `GET /admin/churn` — Admin & kitchen operations dashboard (RBAC protected)
- `GET /api/products` — List all dishes from MongoDB
- `POST /api/portal/products/{productId}/reviews` — Submit a live customer rating & review
- `POST /api/orders` — Submit a new customer order to MySQL and trigger ML catalog/clickstream sync
- `GET /api/orders/user/{userId}` — Poll live order status updates for a customer
- `POST /api/portal/admin/orders/{orderId}/status` — Advance order status without page reload
- `GET /api/portal/admin/live-metrics` — Stream live revenue, category counts, and per-user churn risk scores
- `POST /api/portal/admin/retention/{userId}` — Dispatch a targeted retention incentive to an at-risk user
- `DELETE /api/portal/user/{id}` — Permanently delete a customer account and associated history
- `GET /api/ai/metrics` — Retrieve holdout validation metrics from the ML microservice
- `GET /api/ai/recommendations/{userId}` — Fetch personalized dish recommendations via the ML service
- `GET /api/ai/churn/{userId}` — Evaluate customer churn probability and recommended retention action

### FastAPI Microservice (`http://localhost:8000`)
- `GET /` — Health check
- `GET /metrics` — Expose model validation metrics (Accuracy, ROC-AUC, Precision, Recall, Precision@3)
- `GET /get-recommendations/{user_id}` — Return top-N similar dishes using TF-IDF cosine similarity + clickstream weights
- `GET /predict-churn/{user_id}` — Predict churn probability from stored user metrics
- `POST /predict-churn/live` — Predict churn probability in real time from live behavioral features (`X-Internal-Token` required)
- `POST /sync` — Hot-reload live MongoDB products and clickstream logs (`X-Internal-Token` required)
---

## What I'd Improve Next

- **Containerized Cloud Deployment:** Package the Spring Boot app, FastAPI microservice, and MySQL into a multi-service `docker-compose.yml` and deploy a live public demo (Render / Railway + MongoDB Atlas) with seeded read-only demo accounts.
- **Spring Security + BCrypt / JWT:** Migrate custom session interception and SHA-256 password hashing to Spring Security with BCrypt password encoding and CSRF protection.
- **Asynchronous Event Streaming:** Replace synchronous `/sync` HTTP calls after checkout with a lightweight message broker (Redis Streams or RabbitMQ) so order placement never waits on ML catalog reloads.
- **Automated Integration Test Suite:** Add JUnit 5 + Testcontainers (MySQL & MongoDB) and `pytest` API contract tests covering checkout, RBAC boundaries, and ML fallback behavior when the Python service is offline.