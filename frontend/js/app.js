/* Life Simulator - shared state, calculations, rendering, and demo interactions. */
(function () {
    "use strict";

    var API_CONFIG = { baseUrl: window.LIFE_SIMULATOR_API_BASE_URL || "http://localhost:8080/api/v1" };
    var csrfRequest;
    var API_ENDPOINTS = {
        changePassword: "/auth/change-password",
        securityQuestions: "/auth/security-questions",
        recoveryStart: "/auth/recovery/start",
        recoveryVerify: "/auth/recovery/verify",
        recoveryReset: "/auth/recovery/reset-password"
    };
    var API_CLIENT = {
        request: function (method, endpoint, body) {
            var safeMethod = ["GET", "HEAD", "OPTIONS"].indexOf(method) !== -1;
            var send = function () {
                var headers = { "Content-Type": "application/json" };
                var token = readCookie("XSRF-TOKEN");
                if (!safeMethod && token) headers["X-XSRF-TOKEN"] = token;
                var options = { method: method, credentials: "include", headers: headers };
                if (body !== undefined) options.body = JSON.stringify(body);
                return fetch(API_CONFIG.baseUrl + endpoint, options);
            };
            var request = safeMethod || endpoint === "/auth/csrf" ? Promise.resolve() : ensureCsrf();
            return request.then(send).then(function (response) {
                return response.text().then(function (text) {
                    var payload = text ? JSON.parse(text) : null;
                    if (!response.ok) {
                        return Promise.reject(payload || { code: "REQUEST_FAILED", message: "The request failed." });
                    }
                    return payload;
                });
            });
        },
        bootstrapCsrf: function () { return this.request("GET", "/auth/csrf"); },
        register: function (body) { return this.request("POST", "/auth/register", body); },
        login: function (body) { return this.request("POST", "/auth/login", body); },
        logout: function () { return this.request("POST", "/auth/logout"); },
        profile: function () { return this.request("GET", "/users/me"); },
        updateProfile: function (body) { return this.request("PUT", "/users/me", body); },
        preferences: function () { return this.request("GET", "/users/me/preferences"); },
        updatePreferences: function (body) { return this.request("PUT", "/users/me/preferences", body); },
        goals: function () { return this.request("GET", "/goals"); },
        createGoal: function (body) { return this.request("POST", "/goals", body); },
        income: function () { return this.request("GET", "/income"); },
        createIncome: function (body) { return this.request("POST", "/income", body); },
        updateIncome: function (id, body) { return this.request("PUT", "/income/" + id, body); },
        deleteIncome: function (id) { return this.request("DELETE", "/income/" + id); },
        expenses: function () { return this.request("GET", "/expenses"); },
        createExpense: function (body) { return this.request("POST", "/expenses", body); },
        updateExpense: function (id, body) { return this.request("PUT", "/expenses/" + id, body); },
        deleteExpense: function (id) { return this.request("DELETE", "/expenses/" + id); },
        budgetSummary: function () { return this.request("GET", "/budget/summary"); },
        unavailable: function (endpoint) {
            return Promise.reject({ code: "NOT_IMPLEMENTED", endpoint: API_CONFIG.baseUrl + endpoint, message: "This operation is not implemented by the backend yet." });
        },
        changePassword: function () { return this.unavailable(API_ENDPOINTS.changePassword); },
        saveSecurityQuestions: function () { return this.unavailable(API_ENDPOINTS.securityQuestions); },
        startRecovery: function () { return this.unavailable(API_ENDPOINTS.recoveryStart); },
        verifyRecovery: function () { return this.unavailable(API_ENDPOINTS.recoveryVerify); },
        resetPassword: function () { return this.unavailable(API_ENDPOINTS.recoveryReset); }
    };
    function readCookie(name) {
        var prefix = name + "=";
        var cookie = document.cookie.split(";").map(function (item) { return item.trim(); }).find(function (item) { return item.indexOf(prefix) === 0; });
        return cookie ? decodeURIComponent(cookie.substring(prefix.length)) : null;
    }
    function ensureCsrf() {
        if (readCookie("XSRF-TOKEN")) return Promise.resolve();
        if (!csrfRequest) csrfRequest = API_CLIENT.bootstrapCsrf().finally(function () { csrfRequest = null; });
        return csrfRequest;
    }
    var STORAGE_KEY = "life-simulator";
    var PERSONAL_DATA_KEY = "life-simulator-personal-data";
    var ACCOUNT_KEY = "life-simulator-personal-account";
    var SESSION_KEY = "life-simulator-demo-session";
    var STORAGE_MIGRATIONS = [
        { oldKey: "plan-b-life-simulator", newKey: STORAGE_KEY, json: true },
        { oldKey: "plan-b-personal-data", newKey: PERSONAL_DATA_KEY, json: true },
        { oldKey: "plan-b-personal-account", newKey: ACCOUNT_KEY, json: true },
        { oldKey: "plan-b-demo-session", newKey: SESSION_KEY },
        { oldKey: "plan-b-session-mode", newKey: "life-simulator-session-mode" },
        { oldKey: "plan-b-onboarding-mode", newKey: "life-simulator-onboarding-mode" }
    ];
    var defaultData = {
        goals: [
            { id: "g1", title: "Complete University Studies", description: "Finish the current degree.", category: "Education", priority: "High", targetDate: "2027-06-30", hours: 10, budget: 0, status: "In Progress", progress: 65 },
            { id: "g2", title: "Build Software Project", description: "Create a portfolio project.", category: "Career", priority: "High", targetDate: "2027-03-31", hours: 5, budget: 150, status: "In Progress", progress: 35 },
            { id: "g3", title: "Save for a New Laptop", description: "Build a laptop fund.", category: "Financial", priority: "Medium", targetDate: "2027-08-31", hours: 1, budget: 400, status: "Planning", progress: 40 },
            { id: "g4", title: "Learn a New Technology", description: "Develop a new technical skill.", category: "Personal", priority: "Low", targetDate: "2027-05-31", hours: 3, budget: 0, status: "In Progress", progress: 20 }
        ],
        commitments: [
            { id: "c1", title: "University Classes", day: "Monday", time: "09:00", duration: 12, type: "Fixed", category: "Education" },
            { id: "c2", title: "Part-time Work", day: "Tuesday", time: "14:00", duration: 6, type: "Fixed", category: "Work" },
            { id: "c3", title: "Family commitments", day: "Saturday", time: "11:00", duration: 4, type: "Flexible", category: "Personal" }
        ],
        income: [{ id: "i1", title: "Part-time salary", amount: 800, frequency: "Monthly", category: "Work" }],
        expenses: [
            { id: "e1", title: "Living expenses", amount: 300, frequency: "Monthly", category: "Living" },
            { id: "e2", title: "Transport", amount: 150, frequency: "Monthly", category: "Transport" }
        ],
        settings: { weeklyCapacity: 40, savingsTarget: 250, name: "Your Workspace", theme: "light", language: "English", notifications: true, email: "demo@lifesimulator.local" },
        budgetSummary: null
    };

    migrateStorage();
    var data = loadData();
    var sidebar = document.getElementById("sidebar");
    var navItems = document.querySelectorAll(".nav-item[data-page]");
    var pages = document.querySelectorAll(".page");
    var pageTitle = document.getElementById("page-title");
    var currency = new Intl.NumberFormat("en-US", { style: "currency", currency: "USD", maximumFractionDigits: 0 });

    function clone(value) { return JSON.parse(JSON.stringify(value)); }
    function migrateStorage() {
        STORAGE_MIGRATIONS.forEach(function (migration) {
            try {
                var oldValue = localStorage.getItem(migration.oldKey);
                if (oldValue === null || localStorage.getItem(migration.newKey) !== null) return;
                if (migration.json) {
                    var parsed = JSON.parse(oldValue);
                    if (!parsed || typeof parsed !== "object") return;
                }
                localStorage.setItem(migration.newKey, oldValue);
                if (localStorage.getItem(migration.newKey) === oldValue) localStorage.removeItem(migration.oldKey);
            } catch (error) {
                console.warn("Life Simulator could not migrate saved data.", error);
            }
        });
    }
    function loadStoredData(storageKey) {
        try {
            var saved = localStorage.getItem(storageKey);
            if (!saved) return clone(defaultData);
            var parsed = JSON.parse(saved);
            return Object.assign(clone(defaultData), parsed, { settings: Object.assign(clone(defaultData.settings), parsed.settings || {}) });
        } catch (error) {
            console.warn("Life Simulator could not load saved data.", error);
            return clone(defaultData);
        }
    }
    function loadData() { return loadStoredData(STORAGE_KEY); }
    function saveData() {
        var storageKey = localStorage.getItem("life-simulator-session-mode") === "personal" || localStorage.getItem("life-simulator-onboarding-mode") === "personal" ? PERSONAL_DATA_KEY : STORAGE_KEY;
        localStorage.setItem(storageKey, JSON.stringify(data));
    }
    function saveAccount(account) { localStorage.setItem(ACCOUNT_KEY, JSON.stringify({ name: account.name, email: account.email })); }
    function loadAccount() {
        try {
            var account = JSON.parse(localStorage.getItem(ACCOUNT_KEY) || "null");
            if (!account) return null;
            if (Object.prototype.hasOwnProperty.call(account, "password")) {
                delete account.password;
                localStorage.setItem(ACCOUNT_KEY, JSON.stringify({ name: account.name, email: account.email }));
            }
            return account;
        } catch (error) { return null; }
    }
    function resetData() {
        if (window.confirm("Reset all demo goals, commitments, and budget data?")) {
            if (localStorage.getItem("life-simulator-session-mode") === "personal") {
                localStorage.removeItem(STORAGE_KEY);
                window.alert("Demo data was reset. Your personal frontend profile was not changed.");
                return;
            }
            var preferences = clone(data.settings);
            data = clone(defaultData);
            data.settings = preferences;
            saveData();
            renderAll();
            renderSettings();
        }
    }
    function esc(value) {
        return String(value == null ? "" : value).replace(/[&<>"']/g, function (char) {
            return ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#039;" })[char];
        });
    }
    function money(value) { return currency.format(Number(value) || 0); }
    function totalHours() { return data.commitments.reduce(function (sum, item) { return sum + Number(item.duration || 0); }, 0); }
    function goalHours() { return data.goals.filter(function (goal) { return goal.status !== "Completed"; }).reduce(function (sum, goal) { return sum + Number(goal.hours || 0); }, 0); }
    function monthlyValue(item) { return Number(item.amount || 0) * (item.frequency === "Weekly" || item.frequency === "WEEKLY" ? 4.33 : 1); }
    function totals() {
        if (localStorage.getItem("life-simulator-session-mode") === "personal" && data.budgetSummary) {
            return { income: Number(data.budgetSummary.totalMonthlyIncome), expenses: Number(data.budgetSummary.totalMonthlyExpenses), balance: Number(data.budgetSummary.remainingMonthlyBalance), available: Math.max(0, data.settings.weeklyCapacity - totalHours()), required: goalHours() };
        }
        var income = data.income.reduce(function (sum, item) { return sum + monthlyValue(item); }, 0);
        var expenses = data.expenses.reduce(function (sum, item) { return sum + monthlyValue(item); }, 0);
        return { income: income, expenses: expenses, balance: income - expenses, available: Math.max(0, data.settings.weeklyCapacity - totalHours()), required: goalHours() };
    }
    function dateText(value) {
        if (!value) return "No target date";
        return new Date(value + "T00:00:00").toLocaleDateString("en-US", { month: "short", year: "numeric" });
    }
    function badge(status) {
        var type = status === "Completed" || status === "On Track" ? "success" : status === "Planning" || status === "On Hold" ? "neutral" : "warning";
        return '<span class="status-badge ' + type + '">' + esc(status) + "</span>";
    }
    function actionButtons(type, id) {
        return '<div class="row-actions"><button class="text-button" data-edit="' + type + '" data-id="' + id + '">Edit</button><button class="text-button danger-link" data-delete="' + type + '" data-id="' + id + '">Delete</button></div>';
    }

    function showPage(pageId) {
        pages.forEach(function (page) { page.classList.remove("active"); });
        var selected = document.getElementById(pageId);
        if (selected) selected.classList.add("active");
        navItems.forEach(function (item) { item.classList.toggle("active", item.dataset.page === pageId || (pageId === "profile" && item.dataset.page === "settings")); });
        var button = document.querySelector('.nav-item[data-page="' + pageId + '"]');
        if (pageTitle) pageTitle.textContent = pageId === "profile" ? "My Profile" : (button ? button.dataset.title : pageId);
        var sidebar = document.getElementById("sidebar");
        if (sidebar) sidebar.classList.remove("open");
    }

    function renderOverview() {
        var t = totals();
        var page = document.getElementById("overview");
        page.querySelector(".stats-grid").innerHTML =
            stat("Active Goals", data.goals.filter(function (g) { return g.status !== "Completed"; }).length, "Goals in your life plan", "purple", "◎") +
            stat("Available Time", t.available + ' <small>hrs/week</small>', "Time available for your goals", "blue", "◷") +
            stat("Monthly Savings", money(Math.max(0, t.balance - data.settings.savingsTarget)), "After planned savings", "green", "$") +
            stat("Active Conflicts", getConflicts().length, "Needs your attention", "orange", "!");
        var upcoming = data.goals.filter(function (goal) { return goal.status !== "Completed" && goal.targetDate; }).sort(function (a, b) { return new Date(a.targetDate) - new Date(b.targetDate); })[0];
        document.getElementById("overview-committed").textContent = totalHours() + " hrs";
        document.getElementById("overview-income").textContent = money(t.income);
        document.getElementById("overview-expenses").textContent = money(t.expenses);
        document.getElementById("overview-balance").textContent = money(t.balance);
        document.getElementById("overview-deadline").textContent = upcoming ? upcoming.title + " · " + dateText(upcoming.targetDate) : "None";
        page.querySelector(".goals-panel").innerHTML = '<div class="panel-header"><div><h3>Your Priorities</h3><p>Track the goals that matter to you.</p></div><button class="text-button" data-go="life-map">View all →</button></div>' +
            (data.goals.length ? data.goals.map(function (g, i) { return '<div class="goal-item"><div class="goal-icon ' + ["purple-bg", "blue-bg", "green-bg", "orange-bg"][i % 4] + '">' + String(i + 1).padStart(2, "0") + '</div><div class="goal-details"><strong>' + esc(g.title) + '</strong><span>' + esc(g.category) + " · Target: " + dateText(g.targetDate) + '</span><div class="progress-track"><div class="progress-fill purple-fill" style="width:' + Math.min(100, Number(g.progress || 0)) + '%"></div></div></div><strong class="progress-label">' + Number(g.progress || 0) + '%</strong></div>'; }).join("") : '<p class="empty-state">No goals yet. Add your first goal in Life Map.</p>');
        var conflictBox = page.querySelector(".conflicts-panel");
        conflictBox.innerHTML = '<div class="panel-header"><div><h3>Attention Required</h3><p>Issues affecting your current plan.</p></div><span class="status-badge ' + (getConflicts().length ? "danger" : "success") + '">' + getConflicts().length + " Issues</span></div>" +
            (getConflicts().slice(0, 3).map(function (c) { return '<div class="conflict-item"><span class="conflict-indicator"></span><div><strong>' + esc(c.title) + '</strong><p>' + esc(c.explanation) + '</p><button class="text-button" data-go="conflicts">Review conflict →</button></div></div>'; }).join("") || '<p class="empty-state">Your current plan has no detected conflicts.</p>');
    }
    function stat(label, value, note, color, symbol) { return '<article class="stat-card"><div class="stat-top"><span>' + label + '</span><span class="stat-symbol ' + color + '">' + symbol + '</span></div><h2>' + value + '</h2><span class="stat-note">' + note + "</span></article>"; }

    function renderLifeMap() {
        var page = document.getElementById("life-map");
        page.querySelector(".compact-stats").innerHTML = statSimple("Total Goals", data.goals.length) + statSimple("In Progress", data.goals.filter(function (g) { return g.status === "In Progress"; }).length) + statSimple("Completed", data.goals.filter(function (g) { return g.status === "Completed"; }).length) + statSimple("On Hold", data.goals.filter(function (g) { return g.status === "On Hold"; }).length);
        page.querySelector(".roadmap").innerHTML = data.goals.map(function (g) { return '<div class="roadmap-node"><div class="roadmap-dot purple-dot"></div><div class="roadmap-card"><span class="eyebrow">' + esc(g.category).toUpperCase() + '</span><h3>' + esc(g.title) + '</h3><p>Target: ' + dateText(g.targetDate) + " · " + Number(g.progress || 0) + "% progress</p></div></div>"; }).join('<div class="roadmap-line"></div>') || '<p class="empty-state">Add a goal to build your roadmap.</p>';
        page.querySelector("tbody").innerHTML = data.goals.map(function (g) { return "<tr><td><strong>" + esc(g.title) + "</strong><br><small>" + esc(g.description) + "</small></td><td>" + esc(g.category) + "</td><td>" + dateText(g.targetDate) + "</td><td>" + badge(g.status) + actionButtons("goal", g.id) + "</td></tr>"; }).join("") || '<tr><td colspan="4" class="empty-state">No goals yet.</td></tr>';
    }
    function statSimple(label, value) { return '<article class="stat-card"><span>' + label + '</span><h2>' + value + "</h2></article>"; }

    function renderSchedule() {
        var page = document.getElementById("schedule"), t = totals();
        page.querySelector(".stats-grid").innerHTML = statSimple("Weekly Capacity", data.settings.weeklyCapacity + " <small>hrs</small>") + statSimple("Committed Time", totalHours() + " <small>hrs</small>") + statSimple("Available Time", t.available + " <small>hrs</small>") + statSimple("Goal Requirements", t.required + " <small>hrs</small>");
        page.querySelector(".allocation-list").innerHTML = [["Committed time", totalHours(), "#8170dc"], ["Available for goals", t.available, "#e5a34c"], ["Goal requirements", t.required, "#5797db"]].map(function (row) { var width = Math.min(100, row[1] / Math.max(1, data.settings.weeklyCapacity) * 100); return '<div class="allocation-row"><span>' + row[0] + '</span><strong>' + row[1] + ' hrs</strong><div class="allocation-track"><div style="width:' + width + "%;background:" + row[2] + '"></div></div></div>'; }).join("");
        page.querySelector("tbody").innerHTML = data.commitments.map(function (c) { return "<tr><td>" + esc(c.title) + "</td><td>" + esc(c.day) + " " + esc(c.time) + "</td><td>" + c.duration + " hrs</td><td>" + esc(c.recurrence || "Weekly") + "</td><td>" + esc(c.type) + actionButtons("commitment", c.id) + "</td></tr>"; }).join("") || '<tr><td colspan="5" class="empty-state">No commitments yet.</td></tr>';
    }

    function renderBudget() {
        var page = document.getElementById("budget"), t = totals();
        page.querySelector(".stats-grid").innerHTML = statSimple("Monthly Income", money(t.income)) + statSimple("Monthly Expenses", money(t.expenses)) + statSimple("Monthly Savings", money(Math.max(0, t.balance))) + statSimple("Available Balance", money(t.balance));
        page.querySelector(".budget-number").textContent = money(t.income);
        page.querySelector(".budget-breakdown > span").textContent = "Total monthly income";
        page.querySelector(".legend").innerHTML = "<span><i class=\"legend-dot expense-dot\"></i>Expenses " + money(t.expenses) + "</span><span><i class=\"legend-dot savings-dot\"></i>Target " + money(data.settings.savingsTarget) + "</span><span><i class=\"legend-dot remaining-dot\"></i>Remaining " + money(t.balance) + "</span>";
        var oldEntries = page.querySelector(".budget-entries");
        if (oldEntries) oldEntries.remove();
        page.querySelector(".budget-breakdown").insertAdjacentHTML("beforeend", '<div class="budget-entries"><h4>Income & expenses</h4>' + data.income.concat(data.expenses).map(function (item) { var type = data.income.indexOf(item) !== -1 ? "income" : "expense"; var amount = localStorage.getItem("life-simulator-session-mode") === "personal" ? Number(item.amount || 0) : monthlyValue(item); return '<div class="budget-entry"><span>' + esc(item.title) + ' <small>(' + type + ", " + esc(item.frequency) + ')</small></span><strong>' + money(amount) + '</strong>' + actionButtons(type, item.id) + "</div>"; }).join("") + "</div>");
    }

    function getConflicts() {
        var t = totals(), conflicts = [];
        if (t.required > t.available) conflicts.push({ title: "Weekly time deficit", severity: "High", explanation: "Goals require " + t.required + " hours, but only " + t.available + " are available.", solution: "Reduce goal hours, free commitment time, or change deadlines." });
        if (t.balance < data.settings.savingsTarget) conflicts.push({ title: "Budget constraint", severity: "Medium", explanation: "Your monthly balance is " + money(t.balance) + ", below the " + money(data.settings.savingsTarget) + " savings target.", solution: "Reduce expenses, increase income, or adjust the savings target." });
        var goalBudget = data.goals.reduce(function (sum, goal) { return sum + Number(goal.budget || 0); }, 0);
        if (goalBudget > Math.max(0, t.balance)) conflicts.push({ title: "Goal budget exceeds available funds", severity: "Medium", explanation: "Goal budgets total " + money(goalBudget) + ", while the current monthly balance is " + money(t.balance) + ".", solution: "Prioritize a goal, lower its estimated budget, or improve the monthly balance." });
        var today = new Date();
        data.goals.forEach(function (goal) {
            if (goal.status !== "Completed" && goal.targetDate && new Date(goal.targetDate + "T23:59:59") < today) {
                conflicts.push({ title: "Past goal deadline", severity: "High", explanation: goal.title + " has a target date in the past and is not completed.", solution: "Choose a new target date or mark the goal complete." });
            }
        });
        data.commitments.filter(function (c) { return c.type === "Fixed"; }).forEach(function (a, i, fixed) {
            fixed.slice(i + 1).forEach(function (b) {
                var startA = timeMinutes(a.time), startB = timeMinutes(b.time);
                if (a.day === b.day && startA < startB + Number(b.duration || 0) * 60 && startB < startA + Number(a.duration || 0) * 60) {
                    conflicts.push({ title: "Overlapping fixed commitments", severity: "High", explanation: a.title + " overlaps with " + b.title + " on " + a.day + ".", solution: "Move one commitment or mark it flexible." });
                }
            });
        });
        return conflicts;
    }
    function timeMinutes(value) {
        var parts = String(value || "00:00").split(":");
        return Number(parts[0]) * 60 + Number(parts[1] || 0);
    }
    function renderConflicts() {
        var page = document.getElementById("conflicts"), conflicts = getConflicts(), holder = page.querySelector(".conflict-detail").parentElement;
        holder.innerHTML = '<div class="page-heading"><div><span class="eyebrow">PLAN DIAGNOSTICS</span><h1>Conflict Center</h1><p>Identify constraints that may prevent your goals from being achieved.</p></div><span class="status-badge ' + (conflicts.length ? "danger" : "success") + '">' + conflicts.length + " Active Issues</span></div>" + (conflicts.map(function (c) { return '<article class="panel conflict-detail"><div class="panel-header"><div><h3>' + esc(c.title) + '</h3><p>' + esc(c.explanation) + '</p></div><span class="status-badge danger">' + c.severity + '</span></div><div class="explanation"><strong>Suggested next step</strong><p>' + esc(c.solution) + "</p></div><button class=\"primary-button\" data-go=\"what-if\">Explore Solutions →</button></article>"; }).join("") || '<article class="panel empty-state"><h3>Your plan is clear</h3><p>No time, budget, deadline, or schedule conflicts were detected.</p></article>');
    }
    var scenario = { hours: null, income: null, expenses: null, goalHours: null };
    function renderWhatIf() {
        var t = totals(), input = document.getElementById("hours-input");
        input.min = 0; input.max = Math.max(80, data.settings.weeklyCapacity);
        if (scenario.hours === null) scenario.hours = t.available;
        if (scenario.income === null) scenario.income = t.income;
        if (scenario.expenses === null) scenario.expenses = t.expenses;
        if (scenario.goalHours === null) scenario.goalHours = t.required;
        input.value = scenario.hours;
        document.getElementById("scenario-income").value = Math.round(scenario.income);
        document.getElementById("scenario-expenses").value = Math.round(scenario.expenses);
        document.getElementById("scenario-goal-hours").value = Math.round(scenario.goalHours);
        document.getElementById("hours-value").textContent = input.value;
        document.getElementById("current-hours").textContent = t.available + " hrs";
        document.getElementById("scenario-hours").textContent = input.value + " hrs";
        var difference = Number(input.value) - scenario.goalHours;
        var balance = scenario.income - scenario.expenses;
        var status = document.getElementById("simulation-status");
        var baseConflicts = getConflicts().filter(function (conflict) { return conflict.title !== "Weekly time deficit" && conflict.title !== "Budget constraint" && conflict.title !== "Goal budget exceeds available funds"; }).length;
        var scenarioConflicts = baseConflicts + (difference < 0 ? 1 : 0) + (balance < data.settings.savingsTarget ? 1 : 0) + (data.goals.reduce(function (sum, goal) { return sum + Number(goal.budget || 0); }, 0) > balance ? 1 : 0);
        status.innerHTML = '<span class="status-badge ' + (difference >= 0 && balance >= data.settings.savingsTarget ? "success" : "danger") + '">' + (difference >= 0 && balance >= data.settings.savingsTarget ? "Feasible" : "Needs adjustment") + '</span><p>' + (difference >= 0 ? "Time surplus: " + difference + " hour(s)." : "Time deficit: " + Math.abs(difference) + " hour(s).") + " Scenario balance: " + money(balance) + ".</p>";
        document.getElementById("scenario-comparison").innerHTML = "<div><span>Required time</span><strong>" + scenario.goalHours + " hrs</strong><small>Original: " + t.required + " hrs</small></div><div><span>Monthly balance</span><strong>" + money(balance) + "</strong><small>Original: " + money(t.balance) + "</small></div><div><span>Conflicts</span><strong>" + scenarioConflicts + "</strong><small>Original: " + getConflicts().length + "</small></div>";
    }
    function renderAll() { renderOverview(); renderLifeMap(); renderSchedule(); renderBudget(); renderConflicts(); renderWhatIf(); bindDynamicActions(); updateConflictCount(); }
    function updateConflictCount() { var count = document.querySelector(".nav-item[data-page=\"conflicts\"] .nav-count"); if (count) count.textContent = getConflicts().length; }
    function renderSettings() {
        var theme = document.getElementById("theme-setting");
        var language = document.getElementById("language-setting");
        var notifications = document.getElementById("notifications-setting");
        if (theme) theme.value = data.settings.theme || "light";
        if (language) language.value = data.settings.language || "English";
        if (notifications) notifications.checked = data.settings.notifications !== false;
        document.body.classList.toggle("dark-mode", data.settings.theme === "dark");
    }
    function renderProfile() {
        var name = data.settings.name || "Your Workspace";
        var email = data.settings.email || "demo@lifesimulator.local";
        document.getElementById("profile-name").textContent = name;
        document.getElementById("profile-full-name").textContent = name;
        document.getElementById("profile-email").textContent = email;
        document.getElementById("profile-email-detail").textContent = email;
    }
    function showEntryScreen() {
        document.querySelector(".app-layout").hidden = true;
        document.getElementById("entry-screen").hidden = false;
        showAuthView("welcome");
    }
    function showWorkspace(mode) {
        mode = mode || "demo";
        localStorage.setItem(SESSION_KEY, "active");
        localStorage.setItem("life-simulator-session-mode", mode);
        data = loadStoredData(mode === "personal" ? PERSONAL_DATA_KEY : STORAGE_KEY);
        document.querySelector(".app-layout").hidden = false;
        document.getElementById("entry-screen").hidden = true;
        renderAll();
        renderSettings();
        renderProfile();
        showPage("overview");
        if (mode === "personal") {
            refreshPersonalBudget().catch(function () {
                window.alert("Unable to load your budget from the backend.");
            });
        }
    }
    function logOut() {
        var wasPersonal = localStorage.getItem("life-simulator-session-mode") === "personal";
        profileMenu.hidden = true;
        profileMenuToggle.setAttribute("aria-expanded", "false");
        localStorage.removeItem(SESSION_KEY);
        localStorage.removeItem("life-simulator-session-mode");
        if (wasPersonal) API_CLIENT.logout().catch(function () {});
        showEntryScreen();
    }
    function handleAccountAction(action) {
        profileMenu.hidden = true;
        profileMenuToggle.setAttribute("aria-expanded", "false");
        if (action === "profile") { renderProfile(); showPage("profile"); }
        if (action === "settings" || action === "privacy") { showPage("settings"); }
        if (action === "privacy") window.alert("Your Life Simulator data is stored locally in this browser. No backend account data is connected.");
        if (action === "logout") logOut();
    }

    function showAuthView(view) {
        document.querySelectorAll(".gateway-view").forEach(function (item) { item.classList.toggle("active", item.id === "gateway-" + view); });
        var firstInput = document.querySelector("#gateway-" + view + " input");
        if (firstInput) firstInput.focus();
    }
    function setFormMessage(id, message, success) {
        var element = document.getElementById(id);
        if (element) { element.textContent = message; element.classList.toggle("success-message", Boolean(success)); }
    }
    function backendUnavailable(id) {
        setFormMessage(id, "Backend integration is not connected. Nothing was saved or changed.", false);
    }
    function validEmail(value) { return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value); }
    function formValues(form) { return Object.fromEntries(new FormData(form).entries()); }
    function startPersonalSession(account) {
        showWorkspace("personal");
        data.settings.name = account.name;
        data.settings.email = account.email;
        saveData();
        renderProfile();
        renderOverview();
    }
    function refreshPersonalBudget() {
        var budgetPage = document.getElementById("budget");
        if (budgetPage) budgetPage.setAttribute("aria-busy", "true");
        return Promise.all([API_CLIENT.income(), API_CLIENT.expenses(), API_CLIENT.budgetSummary()]).then(function (values) {
            data.income = values[0] || [];
            data.expenses = values[1] || [];
            data.budgetSummary = values[2];
            renderAll();
            return values[2];
        }).finally(function () {
            if (budgetPage) budgetPage.removeAttribute("aria-busy");
        });
    }
    function openSecurityQuestions() {
        if (localStorage.getItem("life-simulator-session-mode") !== "personal") {
            window.alert("Security questions are available only for a connected Personal Account.");
            return;
        }
        openModal("Security Questions", [
            { name: "question1", label: "Question 1 (required)", type: "select", required: true },
            { name: "answer1", label: "Answer 1 (never stored here)", type: "password", required: true },
            { name: "question2", label: "Question 2 (required)", type: "select", required: true },
            { name: "answer2", label: "Answer 2 (never stored here)", type: "password", required: true },
            { name: "question3", label: "Question 3 (required)", type: "select", required: true },
            { name: "answer3", label: "Answer 3 (never stored here)", type: "password", required: true }
        ], function (values, modal) {
            var questions = [values.question1, values.question2, values.question3];
            if (questions.some(function (value) { return !value; }) || new Set(questions).size !== 3) {
                setFormMessage("modal-message", "Choose exactly three different questions.", false);
                return false;
            }
            API_CLIENT.saveSecurityQuestions(values).catch(function () {
                modal.remove();
                window.alert("Backend integration is not connected. Security questions were not saved.");
            });
            return false;
        }, ["first_school", "favorite_teacher", "childhood_city", "first_job", "favorite_book"]);
    }
    function openChangePassword() {
        if (localStorage.getItem("life-simulator-session-mode") !== "personal") {
            window.alert("Password changes are available only for a connected Personal Account.");
            return;
        }
        openModal("Change Password", [
            { name: "currentPassword", label: "Current password", type: "password", required: true },
            { name: "newPassword", label: "New password", type: "password", required: true },
            { name: "confirmPassword", label: "Confirm new password", type: "password", required: true }
        ], function (values, modal) {
            if (values.newPassword.length < 6 || values.newPassword !== values.confirmPassword) {
                setFormMessage("modal-message", "Use a 6+ character password and matching confirmation.", false);
                return false;
            }
            API_CLIENT.changePassword(values).catch(function () {
                modal.remove();
                window.alert("Backend integration is not connected. The password was not changed.");
            });
            return false;
        });
    }
    function commitOnboarding(values) {
        localStorage.setItem("life-simulator-onboarding-mode", "personal");
        data.settings.name = values.name;
        data.settings.weeklyCapacity = Number(values.availableHours);
        data.settings.savingsTarget = Number(values.savingsTarget);
        data.goals = [{ id: "onboard-" + Date.now(), title: values.goalTitle, description: "Created during onboarding.", category: values.goalCategory, priority: values.goalPriority, targetDate: values.goalDate, hours: Number(values.goalHours), budget: Number(values.goalBudget || 0), status: "Planning", progress: 0 }];
        data.commitments = [
            { id: "work-" + Date.now(), title: "Work", day: "Monday", time: "09:00", duration: Number(values.workHours), type: "Fixed", category: "Work" },
            { id: "study-" + Date.now(), title: "Study", day: "Tuesday", time: "09:00", duration: Number(values.studyHours), type: "Fixed", category: "Education" },
            { id: "family-" + Date.now(), title: "Family commitments", day: "Saturday", time: "10:00", duration: Number(values.familyHours), type: "Flexible", category: "Personal" }
        ];
        data.income = [{ id: "onboard-income", title: "Monthly income", amount: Number(values.monthlyIncome), frequency: "Monthly", category: "Income" }];
        data.expenses = [{ id: "onboard-expense", title: "Recurring expenses", amount: Number(values.monthlyExpenses), frequency: "Monthly", category: "Living" }];
        saveData();
        localStorage.removeItem("life-simulator-onboarding-mode");
        Promise.all([
            API_CLIENT.createIncome({ title: "Monthly income", amount: Number(values.monthlyIncome), frequency: "MONTHLY", category: "Income" }),
            API_CLIENT.createExpense({ title: "Recurring expenses", amount: Number(values.monthlyExpenses), frequency: "MONTHLY", category: "Living" })
        ]).then(function () {
            showWorkspace("personal");
        }).catch(function (error) {
            setFormMessage("onboarding-message", error.detail || error.message || "Unable to save the initial budget.", false);
        });
    }
    function updateOnboardingReview() {
        var form = document.getElementById("onboarding-form"), values = formValues(form);
        document.getElementById("onboarding-review").textContent = "You are creating \"" + (values.goalTitle || "your first goal") + "\" for " + (values.name || "your workspace") + ". Weekly availability: " + (values.availableHours || 0) + " hours. Monthly income: " + money(values.monthlyIncome || 0) + ", recurring expenses: " + money(values.monthlyExpenses || 0) + ".";
    }
    function openDeleteAccount() {
        var modal = document.createElement("div");
        modal.className = "modal-overlay";
        modal.innerHTML = '<div class="modal" role="dialog" aria-modal="true"><div class="modal-header"><h2>Delete account</h2><button type="button" class="icon-button modal-close">✕</button></div><p class="delete-warning">This frontend demo cannot delete a backend account. In Demo Workspace, this clears demo data and the demo session only.</p><form><label>Type DELETE to confirm<input name="confirmation" autocomplete="off" required></label><p class="form-message" id="delete-message"></p><div class="modal-actions"><button type="button" class="secondary-button modal-close">Cancel</button><button class="primary-button danger-button">Confirm deletion</button></div></form></div>';
        document.body.appendChild(modal);
        modal.querySelectorAll(".modal-close").forEach(function (button) { button.onclick = function () { modal.remove(); }; });
        modal.querySelector("form").onsubmit = function (event) {
            event.preventDefault();
            if (new FormData(event.target).get("confirmation") !== "DELETE") { modal.querySelector("#delete-message").textContent = "Type DELETE exactly to continue."; return; }
            var mode = localStorage.getItem("life-simulator-session-mode");
            if (mode === "demo") localStorage.removeItem(STORAGE_KEY);
            if (mode === "personal") {
                window.alert("Demo only: a real account deletion request must be completed by the future backend.");
                localStorage.removeItem(PERSONAL_DATA_KEY);
            }
            localStorage.removeItem(SESSION_KEY);
            localStorage.removeItem("life-simulator-session-mode");
            modal.remove();
            showEntryScreen();
        };
    }

    function openModal(title, fields, onSubmit, selectOptions) {
        var modal = document.createElement("div"); modal.className = "modal-overlay";
        modal.innerHTML = '<div class="modal" role="dialog" aria-modal="true"><div class="modal-header"><h2>' + title + '</h2><button type="button" class="icon-button modal-close">✕</button></div><form><div class="form-grid">' + fields.map(function (field) {
            var control = field.type === "select" ? '<select name="' + field.name + '" ' + (field.required ? "required" : "") + '><option value="">Select a question</option>' + (selectOptions || []).map(function (option) { return '<option value="' + esc(option) + '">' + esc(option.replace(/_/g, " ")) + "</option>"; }).join("") + "</select>" : '<input name="' + field.name + '" type="' + (field.type || "text") + '" value="' + esc(field.value || "") + '" ' + (field.required ? "required" : "") + ' min="' + (field.min || "") + '" step="' + (field.step || "") + '">';
            return '<label>' + field.label + (field.required ? ' <span>*</span>' : "") + control + "</label>";
        }).join("") + '</div><p class="form-message" id="modal-message" role="alert"></p><div class="modal-actions"><button type="button" class="secondary-button modal-close">Cancel</button><button class="primary-button">Save</button></div></form></div>';
        document.body.appendChild(modal);
        modal.querySelectorAll(".modal-close").forEach(function (button) { button.addEventListener("click", function () { modal.remove(); }); });
        modal.querySelector("form").addEventListener("submit", function (event) { event.preventDefault(); var values = Object.fromEntries(new FormData(event.target).entries()); var close = onSubmit(values, modal); if (close !== false) { modal.remove(); saveData(); renderAll(); } });
    }
    function goalForm(existing) { openModal(existing ? "Edit Goal" : "Add Goal", [{ name: "title", label: "Title", value: existing && existing.title, required: true }, { name: "description", label: "Description", value: existing && existing.description }, { name: "category", label: "Category", value: existing && existing.category, required: true }, { name: "priority", label: "Priority", value: existing && existing.priority, required: true }, { name: "targetDate", label: "Target date", type: "date", value: existing && existing.targetDate, required: true }, { name: "hours", label: "Required weekly hours", type: "number", min: 0, value: existing && existing.hours, required: true }, { name: "budget", label: "Estimated budget", type: "number", min: 0, value: existing && existing.budget }, { name: "status", label: "Status", value: existing && existing.status || "Planning", required: true }], function (values) { var goal = Object.assign({ id: existing ? existing.id : "g" + Date.now(), progress: existing ? existing.progress : 0 }, values); goal.hours = Number(goal.hours); goal.budget = Number(goal.budget || 0); if (existing) data.goals[data.goals.indexOf(existing)] = goal; else data.goals.push(goal); }); }
    function commitmentForm(existing) { openModal(existing ? "Edit Commitment" : "Add Commitment", [{ name: "title", label: "Title", value: existing && existing.title, required: true }, { name: "day", label: "Day", value: existing && existing.day, required: true }, { name: "time", label: "Start time", type: "time", value: existing && existing.time, required: true }, { name: "duration", label: "Duration (hours)", type: "number", min: 0.25, step: 0.25, value: existing && existing.duration, required: true }, { name: "recurrence", label: "Recurrence", value: existing && existing.recurrence || "Weekly", required: true }, { name: "type", label: "Type (Fixed or Flexible)", value: existing && existing.type || "Fixed", required: true }, { name: "category", label: "Category", value: existing && existing.category || "Personal" }], function (values) { values.duration = Number(values.duration); if (!values.day || !values.time || values.duration <= 0 || values.duration > 24) { window.alert("Enter a valid day, start time, and duration between 0.25 and 24 hours."); return; } if (existing) data.commitments[data.commitments.indexOf(existing)] = Object.assign(existing, values); else data.commitments.push(Object.assign({ id: "c" + Date.now() }, values)); }); }
    function budgetForm(type, existing) {
        openModal(existing ? "Edit " + type : "Add " + type, [{ name: "title", label: "Name", value: existing && existing.title, required: true }, { name: "amount", label: "Amount", type: "number", min: 0.01, step: 0.01, value: existing && existing.amount, required: true }, { name: "frequency", label: "Frequency (Monthly or Weekly)", value: existing && existing.frequency === "MONTHLY" ? "Monthly" : existing && existing.frequency === "WEEKLY" ? "Weekly" : "Monthly", required: true }, { name: "category", label: "Category", value: existing && existing.category || "Other", required: true }], function (values, modal) {
            values.amount = Number(values.amount);
            if (localStorage.getItem("life-simulator-session-mode") !== "personal") {
                var demoList = type === "income" ? data.income : data.expenses;
                if (existing) demoList[demoList.indexOf(existing)] = Object.assign(existing, values);
                else demoList.push(Object.assign({ id: type[0] + Date.now() }, values));
                return;
            }
            var body = { title: values.title, amount: values.amount, frequency: values.frequency.toUpperCase(), category: values.category };
            var operation = existing ? (type === "income" ? API_CLIENT.updateIncome(existing.id, body) : API_CLIENT.updateExpense(existing.id, body)) : (type === "income" ? API_CLIENT.createIncome(body) : API_CLIENT.createExpense(body));
            operation.then(function () { modal.remove(); return refreshPersonalBudget(); }).catch(function (error) {
                setFormMessage("modal-message", error.detail || error.message || "Unable to save this budget entry.", false);
            });
            return false;
        });
    }

    function bindDynamicActions() {
        document.querySelectorAll("[data-go]").forEach(function (button) { button.onclick = function () { showPage(button.dataset.go); }; });
        document.querySelectorAll("[data-edit]").forEach(function (button) { button.onclick = function () { var type = button.dataset.edit; var list = type === "goal" ? data.goals : type === "commitment" ? data.commitments : type === "income" ? data.income : data.expenses; var item = list.find(function (x) { return x.id === button.dataset.id; }); if (type === "goal") goalForm(item); else if (type === "commitment") commitmentForm(item); else budgetForm(type, item); }; });
        document.querySelectorAll("[data-delete]").forEach(function (button) { button.onclick = function () { if (!window.confirm("Delete this item?")) return; var type = button.dataset.delete; if (localStorage.getItem("life-simulator-session-mode") === "personal" && (type === "income" || type === "expense")) { (type === "income" ? API_CLIENT.deleteIncome(button.dataset.id) : API_CLIENT.deleteExpense(button.dataset.id)).then(refreshPersonalBudget).catch(function () { window.alert("Unable to delete this budget entry."); }); return; } var key = type === "goal" ? "goals" : type === "commitment" ? "commitments" : type === "income" ? "income" : "expenses"; data[key] = data[key].filter(function (x) { return x.id !== button.dataset.id; }); saveData(); renderAll(); }; });
    }

    sidebar.addEventListener("click", function (event) {
        var item = event.target.closest(".nav-item[data-page]");
        if (item && sidebar.contains(item)) showPage(item.dataset.page);
    });
    document.getElementById("brand-home").addEventListener("click", function () { showPage("overview"); });
    document.getElementById("brand-home").addEventListener("keydown", function (event) {
        if (event.key === "Enter" || event.key === " ") { event.preventDefault(); showPage("overview"); }
    });
    document.getElementById("menu-toggle").addEventListener("click", function () { document.getElementById("sidebar").classList.toggle("open"); });
    document.getElementById("add-goal").onclick = function () { goalForm(); };
    document.getElementById("add-commitment").onclick = function () { commitmentForm(); };
    document.getElementById("add-income").onclick = function () { budgetForm("income"); };
    document.getElementById("add-expense").onclick = function () { budgetForm("expense"); };
    document.getElementById("hours-input").addEventListener("input", function (event) { scenario.hours = Number(event.target.value); renderWhatIf(); });
    document.getElementById("scenario-income").addEventListener("input", function (event) { scenario.income = Math.max(0, Number(event.target.value)); renderWhatIf(); });
    document.getElementById("scenario-expenses").addEventListener("input", function (event) { scenario.expenses = Math.max(0, Number(event.target.value)); renderWhatIf(); });
    document.getElementById("scenario-goal-hours").addEventListener("input", function (event) { scenario.goalHours = Math.max(0, Number(event.target.value)); renderWhatIf(); });
    document.getElementById("run-simulation").onclick = renderWhatIf;
    document.getElementById("reset-simulation").onclick = function () { scenario = { hours: null, income: null, expenses: null, goalHours: null }; renderWhatIf(); };
    document.querySelectorAll("[data-reset-demo]").forEach(function (button) { button.onclick = resetData; });
    document.querySelectorAll("[data-auth-view]").forEach(function (button) {
        button.addEventListener("click", function () { showAuthView(button.dataset.authView); });
    });
    document.querySelectorAll("[data-toggle-password]").forEach(function (button) {
        button.addEventListener("click", function () {
            var input = document.getElementById(button.dataset.togglePassword);
            input.type = input.type === "password" ? "text" : "password";
            button.textContent = input.type === "password" ? "Show" : "Hide";
        });
    });
    document.getElementById("signin-form").addEventListener("submit", function (event) {
        event.preventDefault();
        var values = formValues(event.target);
        if (!validEmail(values.email) || values.password.length < 6) { setFormMessage("signin-message", "Enter a valid email and a password of at least 6 characters."); return; }
        setFormMessage("signin-message", "Signing in...", true);
        API_CLIENT.login({ email: values.email, password: values.password }).then(function (account) {
            startPersonalSession({ name: account.fullName || account.email, email: account.email });
        }).catch(function (error) {
            setFormMessage("signin-message", error.detail || error.message || "Unable to sign in.", false);
        });
    });
    document.getElementById("signup-form").addEventListener("submit", function (event) {
        event.preventDefault();
        var values = formValues(event.target);
        if (!validEmail(values.email)) { setFormMessage("signup-message", "Enter a valid email address."); return; }
        if (values.password.length < 6) { setFormMessage("signup-message", "Password must be at least 6 characters."); return; }
        if (values.password !== values.confirm) { setFormMessage("signup-message", "Passwords do not match."); return; }
        setFormMessage("signup-message", "Creating your account...", true);
        API_CLIENT.register({ fullName: values.name.trim(), email: values.email.trim(), password: values.password }).then(function () {
            return API_CLIENT.login({ email: values.email.trim(), password: values.password });
        }).then(function (account) {
            saveAccount({ name: account.fullName || values.name.trim(), email: account.email });
            showAuthView("onboarding");
            document.querySelector("#onboarding-form [name=name]").value = values.name.trim();
        }).catch(function (error) {
            setFormMessage("signup-message", error.detail || error.message || "Unable to create the account.", false);
        });
    });
    document.getElementById("forgot-form").addEventListener("submit", function (event) {
        event.preventDefault();
        var values = formValues(event.target);
        if (!validEmail(values.email)) { setFormMessage("forgot-message", "Enter a valid email address."); return; }
        API_CLIENT.startRecovery({ accountIdentifier: values.email }).catch(function () {
            setFormMessage("forgot-message", "Backend recovery is not connected. No questions were loaded and no recovery state was created.", false);
        });
    });
    document.getElementById("reset-form").addEventListener("submit", function (event) {
        event.preventDefault();
        var values = formValues(event.target);
        if (!values.recoverySession.trim()) { setFormMessage("reset-message", "A backend-issued recovery session is required."); return; }
        if (values.password.length < 6 || values.password !== values.confirm) { setFormMessage("reset-message", "Use a 6+ character password and matching confirmation."); return; }
        API_CLIENT.resetPassword(values).catch(function () {
            setFormMessage("reset-message", "Backend recovery is not connected. The password was not changed.", false);
        });
    });
    document.getElementById("recovery-questions-form").addEventListener("submit", function (event) {
        event.preventDefault();
        var values = formValues(event.target);
        API_CLIENT.verifyRecovery(values).catch(function () {
            setFormMessage("recovery-questions-message", "Backend recovery is not connected. Answers were not sent or stored.", false);
        });
    });
    var onboardingStep = 1;
    function setOnboardingStep(nextStep) {
        onboardingStep = Math.max(1, Math.min(5, nextStep));
        document.querySelectorAll(".onboarding-step").forEach(function (step) { step.classList.toggle("active", Number(step.dataset.step) === onboardingStep); });
        document.getElementById("onboarding-step-label").textContent = "Step " + onboardingStep + " of 5";
        document.getElementById("onboarding-progress-bar").style.width = (onboardingStep * 20) + "%";
        document.getElementById("onboarding-back").disabled = onboardingStep === 1;
        document.getElementById("onboarding-next").textContent = onboardingStep === 5 ? "Create Initial Plan" : "Next";
        if (onboardingStep === 5) updateOnboardingReview();
    }
    document.getElementById("onboarding-back").addEventListener("click", function () { setOnboardingStep(onboardingStep - 1); });
    document.getElementById("onboarding-next").addEventListener("click", function () {
        var form = document.getElementById("onboarding-form"), step = form.querySelector('.onboarding-step[data-step="' + onboardingStep + '"]');
        if (!step.querySelector(":invalid")) {
            if (onboardingStep === 5) { if (form.querySelector('[name="confirm"]').checked) commitOnboarding(formValues(form)); else setFormMessage("onboarding-message", "Confirm the details before creating your plan."); }
            else { setFormMessage("onboarding-message", ""); setOnboardingStep(onboardingStep + 1); }
        } else { setFormMessage("onboarding-message", "Complete the required fields in this step before continuing."); }
    });

    var profileMenuToggle = document.getElementById("profile-menu-toggle");
    var profileMenu = document.getElementById("profile-menu");
    profileMenuToggle.addEventListener("click", function (event) {
        event.stopPropagation();
        profileMenu.hidden = !profileMenu.hidden;
        profileMenuToggle.setAttribute("aria-expanded", String(!profileMenu.hidden));
    });
    document.querySelectorAll("[data-account-action]").forEach(function (button) {
        button.addEventListener("click", function () { handleAccountAction(button.dataset.accountAction); });
    });
    document.addEventListener("click", function (event) {
        if (!profileMenu.hidden && !profileMenu.contains(event.target) && event.target !== profileMenuToggle) {
            profileMenu.hidden = true;
            profileMenuToggle.setAttribute("aria-expanded", "false");
        }
    });
    document.getElementById("theme-setting").addEventListener("change", function (event) {
        data.settings.theme = event.target.value;
        saveData();
        renderSettings();
    });
    document.getElementById("language-setting").addEventListener("change", function (event) {
        data.settings.language = event.target.value;
        saveData();
    });
    document.getElementById("notifications-setting").addEventListener("change", function (event) {
        data.settings.notifications = event.target.checked;
        saveData();
    });
    document.getElementById("open-change-password").addEventListener("click", openChangePassword);
    document.getElementById("open-security-questions").addEventListener("click", openSecurityQuestions);
    document.getElementById("open-recovery").addEventListener("click", function () {
        if (localStorage.getItem("life-simulator-session-mode") !== "personal") {
            window.alert("Password recovery is a Personal Account feature and is unavailable in Demo Workspace.");
            return;
        }
        document.querySelector(".app-layout").hidden = true;
        document.getElementById("entry-screen").hidden = false;
        showAuthView("forgot");
    });
    document.getElementById("delete-account").addEventListener("click", openDeleteAccount);

    var assistantPanel = document.getElementById("assistant-panel"), assistantOverlay = document.getElementById("assistant-overlay");
    function closeAssistant() { assistantPanel.classList.remove("open"); assistantOverlay.classList.remove("open"); }
    document.getElementById("open-assistant").onclick = function () { assistantPanel.classList.add("open"); assistantOverlay.classList.add("open"); };
    document.getElementById("close-assistant").onclick = closeAssistant; assistantOverlay.onclick = closeAssistant;
    document.getElementById("assistant-form").onsubmit = function (event) {
        event.preventDefault(); var input = document.getElementById("assistant-input"), text = input.value.trim(); if (!text) return;
        var messages = document.getElementById("assistant-messages"); messages.insertAdjacentHTML("beforeend", '<div class="assistant-message user-message"><div class="message-bubble">' + esc(text) + "</div></div>");
        input.value = ""; messages.insertAdjacentHTML("beforeend", '<div class="assistant-message"><div class="assistant-message-icon">B</div><div class="message-bubble">This is a demo response. I can currently summarize your plan: ' + data.goals.length + " goals, " + totals().available + " available weekly hours, and " + getConflicts().length + " active conflicts.</div></div>"); messages.scrollTop = messages.scrollHeight;
    };
    renderAll();
    renderSettings();
    renderProfile();
    loadAccount();
    if (!localStorage.getItem(SESSION_KEY)) showEntryScreen();
    else if (localStorage.getItem("life-simulator-session-mode") === "personal") {
        data = loadStoredData(PERSONAL_DATA_KEY);
        renderAll();
        renderProfile();
        refreshPersonalBudget().catch(function () {
            window.alert("Unable to load your budget from the backend.");
        });
    }
    document.getElementById("demo-login").addEventListener("click", function () { showWorkspace("demo"); });
})();
