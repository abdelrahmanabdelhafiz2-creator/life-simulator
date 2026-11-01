# Data flow diagrams

## Runtime flow

```mermaid
flowchart TD
    Browser[Static HTML and app.js] --> State[In-memory data object]
    State --> Render[Overview, Life Map, Schedule, Budget, Conflicts]
    State --> Calc[totals and getConflicts]
    Calc --> Render
    State --> Save{saveData}
    Save --> Demo[(LocalStorage: life-simulator)]
    Save --> Personal[(LocalStorage: life-simulator-personal-data)]
    Account[Sign-up form] --> AccountSave[(LocalStorage: life-simulator-personal-account)]
    Session[Demo/sign-in/onboarding] --> Markers[(LocalStorage session markers)]
    WhatIf[What If inputs] --> Scenario[In-memory scenario overrides]
    Scenario --> Simulation[Scenario calculations]
    Simulation --> WhatIfView[What If result UI]
    Assistant[Assistant input] --> DemoReply[Hardcoded demo response]
```

## Feature flow

```mermaid
flowchart LR
    Signup[Sign-up] --> LocalAccount[Local account JSON]
    LocalAccount --> PersonalSession[Personal session marker]
    Onboarding[Onboarding forms] --> Plan[goals + commitments + income + expenses + settings]
    Plan --> PersonalStore[Personal LocalStorage plan]
    GoalForm[Goal form] --> Plan
    ScheduleForm[Commitment form] --> Plan
    BudgetForm[Income/expense form] --> Plan
    Plan --> Time[weekly hours calculation]
    Plan --> Money[monthly budget calculation]
    Plan --> Conflict[conflict rules]
    Time --> Dashboard[overview and schedule]
    Money --> Dashboard
    Conflict --> Dashboard
    WhatIf[temporary overrides] --> Compare[scenario result]
```

## Intended, but not implemented, backend flow

```mermaid
flowchart TD
    Client[Browser] --> API[Future Spring Boot REST API]
    API --> Auth[Spring Security principal]
    Auth --> Service[Owner-scoped services]
    Service --> Repo[JPA repositories]
    Repo --> PostgreSQL[(Future PostgreSQL)]
    Service --> Derived[Dashboard and conflict calculations]
```

The API configuration currently points at localhost but no `fetch`/XHR call reaches it.
