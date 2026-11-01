/* Life Simulator - API client module for personal account */
(function () {
    "use strict";

    var API_CONFIG = { baseUrl: window.LIFE_SIMULATOR_API_BASE_URL || "http://localhost:8080/api/v1" };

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
        scheduleEvents: function () { return this.request("GET", "/schedule-events"); },
        createScheduleEvent: function (body) { return this.request("POST", "/schedule-events", body); },
        updateScheduleEvent: function (id, body) { return this.request("PUT", "/schedule-events/" + id, body); },
        deleteScheduleEvent: function (id) { return this.request("DELETE", "/schedule-events/" + id); },
        scenarios: function () { return this.request("GET", "/scenarios"); },
        createScenario: function (body) { return this.request("POST", "/scenarios", body); },
        updateScenario: function (id, body) { return this.request("PUT", "/scenarios/" + id, body); },
        deleteScenario: function (id) { return this.request("DELETE", "/scenarios/" + id); },
        addScenarioModification: function (id, body) { return this.request("POST", "/scenarios/" + id + "/modifications", body); },
        getScenarioModifications: function (id) { return this.request("GET", "/scenarios/" + id + "/modifications"); },
        conflicts: function () { return this.request("GET", "/conflicts"); },
        detectConflicts: function (body) { return this.request("POST", "/conflicts/detect", body); },
        changePassword: function (body) { return this.request("POST", "/auth/change-password", body); },
        saveSecurityQuestions: function (body) { return this.request("POST", "/security-questions", body); },
        getSecurityQuestions: function () { return this.request("GET", "/security-questions"); },
        startRecovery: function (body) { return this.request("POST", "/auth/recovery/start", body); },
        verifyRecovery: function (body) { return this.request("POST", "/auth/recovery/verify", body); },
        resetPassword: function (body) { return this.request("POST", "/auth/recovery/reset-password", body); }
    };

    function readCookie(name) {
        var prefix = name + "=";
        var cookie = document.cookie.split(";").map(function (item) { return item.trim(); }).find(function (item) { return item.indexOf(prefix) === 0; });
        return cookie ? decodeURIComponent(cookie.substring(prefix.length)) : null;
    }

    var csrfRequest = null;
    function ensureCsrf() {
        if (readCookie("XSRF-TOKEN")) return Promise.resolve();
        if (!csrfRequest) csrfRequest = API_CLIENT.bootstrapCsrf().finally(function () { csrfRequest = null; });
        return csrfRequest;
    }

    // Expose API_CLIENT globally for use in app.js
    window.LIFE_SIMULATOR_API_CLIENT = API_CLIENT;
})();