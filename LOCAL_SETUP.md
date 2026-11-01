# Windows Local Setup & Execution Guide

## Step 1 — Prerequisites

Verify in Windows PowerShell:

```powershell
java -version      # Java 25+
psql --version     # PostgreSQL 15+
node -v            # Node.js 20+
```

## Step 2 — Configure Environment Variables & Initialize Database

Open PowerShell in the `Life-Simulator-Final 1` folder:

```powershell
$env:LIFESIMULATOR_DB_URL="jdbc:postgresql://localhost:5432/life_simulator"
$env:LIFESIMULATOR_DB_USERNAME="postgres"
$env:LIFESIMULATOR_DB_PASSWORD="your_postgres_password"

.\scripts\init-database.ps1
```

## Step 3 — Start the Backend

In the same PowerShell window:

```powershell
.\scripts\start-backend.ps1
```

Verify health in another terminal or browser:
`http://localhost:8080/actuator/health` -> `{"status":"UP"}`

## Step 4 — Start the Frontend

Open a second PowerShell window in `Life-Simulator-Final 1`:

```powershell
.\scripts\start-frontend.ps1
```

Open `http://localhost:5500` in your desktop browser.

## Step 5 — Running Automated Tests Against an Isolated Test Database

```powershell
.\scripts\init-database.ps1 -Database "life_simulator_test"
cd backend
$env:LIFESIMULATOR_DB_URL="jdbc:postgresql://localhost:5432/life_simulator_test"
$env:LIFESIMULATOR_DB_USERNAME="postgres"
$env:LIFESIMULATOR_DB_PASSWORD="your_postgres_password"
.\mvnw.cmd test
```
