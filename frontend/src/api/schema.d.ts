// GENERATED from openapi.json by `npm run generate:api`. Do not edit by hand.

export interface paths {
    "/api/usage/samples": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["record"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list"];
        put?: never;
        post: operations["create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/run-now": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["runNow"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/resume": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["resume"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/pause": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["pause"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/cancel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["cancel"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["approve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/runs/{id}/cancel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["cancel_1"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/dispatch/resume": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["resume_1"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/dispatch/pause": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["pause_1"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/dispatch/mode": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["mode"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/collectors/claude/statusline": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["claudeStatusLine"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["one"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch: operations["patch"];
        trace?: never;
    };
    "/api/routes/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch: operations["patchRoute"];
        trace?: never;
    };
    "/api/plans/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch: operations["patchPlan"];
        trace?: never;
    };
    "/api/executors/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch: operations["patchExecutor"];
        trace?: never;
    };
    "/api/collectors/{collector}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch: operations["switchCollector"];
        trace?: never;
    };
    "/api/collectors/{collector}/sources/{source}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch: operations["switchSource"];
        trace?: never;
    };
    "/api/usage/windows": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["windows"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/usage/windows/{windowId}/samples": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["samples"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/usage/windows/{windowId}/forecasts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["history"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/estimate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["one_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/status": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["status"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/runs": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/runs/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["one_2"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/runs/{id}/transcript": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["transcript"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/routes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["routes"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/forecasts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["latest"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/executors": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["executors"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/events": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["events"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/estimates": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["all"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/dispatch": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["status_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/dispatch/decisions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["decisions"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/collectors": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["collectors"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        SampleRequest: {
            windowId: string;
            /** Format: double */
            usedPercent: number;
            /** Format: date-time */
            takenAt?: string;
            /** Format: date-time */
            resetsAt?: string;
            /** @enum {string} */
            source?: "OAUTH_USAGE" | "CLI" | "LOGS" | "STATUSLINE" | "OWN_RUNS" | "MANUAL";
            note?: string;
        };
        UsageSample: {
            /** Format: int64 */
            id?: number;
            windowId?: string;
            /** Format: date-time */
            takenAt?: string;
            /** Format: double */
            usedPercent?: number;
            /** Format: date-time */
            resetsAt?: string;
            /** @enum {string} */
            source?: "OAUTH_USAGE" | "CLI" | "LOGS" | "STATUSLINE" | "OWN_RUNS" | "MANUAL";
            note?: string;
        };
        EstimateRequest: {
            /** Format: double */
            costPercent?: number;
            /** Format: int32 */
            maxMinutes?: number;
        };
        SpawnRequest: {
            tier?: string;
            routeId?: string;
            needsReview?: boolean;
        };
        TaskRequest: {
            id?: string;
            title: string;
            tier?: string;
            /** Format: int32 */
            rank?: number;
            kind: string;
            prompt: string;
            workspace?: components["schemas"]["WorkspaceRequest"];
            delivery?: string;
            estimate?: components["schemas"]["EstimateRequest"];
            routeId?: string;
            /** Format: date-time */
            deadline?: string;
            every?: string;
            spawn?: components["schemas"]["SpawnRequest"];
            needsReview?: boolean;
            enabled?: boolean;
            parentTaskId?: string;
        };
        WorkspaceRequest: {
            repo: string;
            baseBranch?: string;
        };
        Estimate: {
            /** Format: double */
            costPercent?: number;
            /** Format: int32 */
            maxMinutes?: number;
        };
        Spawn: {
            /** @enum {string} */
            tier?: "SCHEDULED" | "BACKLOG" | "EVERGREEN";
            routeId?: string;
            needsReview?: boolean;
        };
        Task: {
            id?: string;
            title?: string;
            /** @enum {string} */
            tier?: "SCHEDULED" | "BACKLOG" | "EVERGREEN";
            /** Format: int32 */
            rank?: number;
            /** @enum {string} */
            kind?: "CODE" | "CHAT" | "ASSET";
            prompt?: string;
            workspace?: components["schemas"]["Workspace"];
            /** @enum {string} */
            delivery?: "BRANCH" | "COMMIT" | "PULL_REQUEST" | "CLOUD_AGENT" | "FILE";
            estimate?: components["schemas"]["Estimate"];
            routeId?: string;
            parentTaskId?: string;
            needsReview?: boolean;
            enabled?: boolean;
            /** Format: date-time */
            deadline?: string;
            every?: string;
            spawn?: components["schemas"]["Spawn"];
            /** @enum {string} */
            source?: "YAML" | "API";
            file?: string;
            /** @enum {string} */
            status?: "NEEDS_REVIEW" | "READY" | "RUNNING" | "DONE" | "FAILED" | "CANCELLED" | "PAUSED" | "REMOVED";
            /** Format: date-time */
            lastRunAt?: string;
            /** Format: date-time */
            createdAt?: string;
            /** Format: date-time */
            updatedAt?: string;
        };
        Workspace: {
            repo?: string;
            baseBranch?: string;
        };
        RunNowRequest: {
            executorId?: string;
        };
        Run: {
            /** Format: int64 */
            id?: number;
            taskId?: string;
            executorId?: string;
            planId?: string;
            /** @enum {string} */
            status?: "QUEUED" | "RUNNING" | "SUCCEEDED" | "FAILED" | "TIMED_OUT" | "CANCELLED";
            /** Format: date-time */
            createdAt?: string;
            /** Format: date-time */
            startedAt?: string;
            /** Format: date-time */
            endedAt?: string;
            usageBefore?: components["schemas"]["WindowUsage"][];
            usageAfter?: components["schemas"]["WindowUsage"][];
            message?: string;
            resultLink?: string;
            branch?: string;
            worktreePath?: string;
            transcriptPath?: string;
            /** Format: int32 */
            exitCode?: number;
            prompt?: string;
            /** Format: double */
            estimatePercent?: number;
            /** Format: double */
            actualCostPercent?: number;
            costWindowId?: string;
            /** @enum {string} */
            trigger?: "DISPATCHED" | "RUN_NOW";
        };
        WindowUsage: {
            windowId?: string;
            /** Format: double */
            usedPercent?: number;
            /** Format: date-time */
            takenAt?: string;
        };
        PauseRequest: {
            planId?: string;
            reason?: string;
        };
        DispatchDecision: {
            /** Format: int64 */
            id?: number;
            /** Format: int64 */
            tick?: number;
            /** Format: date-time */
            at?: string;
            /** @enum {string} */
            mode?: "DRY_RUN" | "LIVE";
            taskId?: string;
            taskTitle?: string;
            executorId?: string;
            planId?: string;
            /** @enum {string} */
            decision?: "WOULD_RUN" | "LAUNCHED" | "SKIPPED" | "IDLE";
            reason?: string;
            /** Format: double */
            spendableBefore?: number;
            /** Format: double */
            estimatePercent?: number;
            /** Format: int64 */
            runId?: number;
        };
        DispatchStatus: {
            /** @enum {string} */
            mode?: "DRY_RUN" | "LIVE";
            paused?: boolean;
            pause?: components["schemas"]["Pause"];
            /** Format: date-time */
            lastDecisionAt?: string;
            plans?: components["schemas"]["PlanDispatch"][];
            decisions?: components["schemas"]["DispatchDecision"][];
        };
        Forecast: {
            /** Format: int64 */
            id?: number;
            windowId?: string;
            /** Format: date-time */
            computedAt?: string;
            /** Format: date-time */
            resetsAt?: string;
            /** Format: double */
            usedPercent?: number;
            /** Format: double */
            leftoverP10?: number;
            /** Format: double */
            leftoverP50?: number;
            /** Format: double */
            leftoverP90?: number;
            /** Format: double */
            cautionPercentile?: number;
            /** Format: double */
            leftoverAtCaution?: number;
            /** Format: double */
            reservePercent?: number;
            /** Format: double */
            spendablePercent?: number;
            inProtectedHours?: boolean;
            /** @enum {string} */
            status?: "OK" | "COLD_START" | "STALE";
            basis?: string;
            /** Format: int32 */
            basisPairs?: number;
            /** Format: double */
            basisHours?: number;
            /** Format: int32 */
            basisCycles?: number;
            /** Format: double */
            actualLeftover?: number;
            /** Format: date-time */
            scoredAt?: string;
        };
        Pause: {
            scope?: string;
            /** Format: date-time */
            pausedAt?: string;
            reason?: string;
        };
        PlanDispatch: {
            planId?: string;
            name?: string;
            paused?: boolean;
            pause?: components["schemas"]["Pause"];
            busy?: boolean;
            /** Format: double */
            budgetPercent?: number;
            budgetReason?: string;
            windows?: components["schemas"]["WindowBudget"][];
        };
        WindowBudget: {
            windowId?: string;
            kind?: string;
            /** Format: int32 */
            lengthMinutes?: number;
            longest?: boolean;
            open?: boolean;
            note?: string;
            forecast?: components["schemas"]["Forecast"];
        };
        ModeRequest: {
            mode: string;
        };
        EstimateChanges: {
            /** Format: double */
            costPercent?: number | null;
            /** Format: int32 */
            maxMinutes?: number | null;
        };
        /** @description Fields to change (JSON Merge Patch). null resets a field to its default. */
        TaskChanges: {
            title?: string | null;
            tier?: string | null;
            /** Format: int32 */
            rank?: number | null;
            kind?: string | null;
            prompt?: string | null;
            workspace?: components["schemas"]["WorkspaceChanges"];
            delivery?: string | null;
            estimate?: components["schemas"]["EstimateChanges"];
            routeId?: string | null;
            /** Format: date-time */
            deadline?: string | null;
            every?: string | null;
            spawn?: components["schemas"]["SpawnRequest"];
            needsReview?: boolean | null;
            enabled?: boolean | null;
        };
        WorkspaceChanges: {
            repo?: string | null;
            baseBranch?: string | null;
        };
        RouteChanges: {
            name?: string;
            executorIds?: string[];
        };
        Executor: {
            id?: string;
            planId?: string;
            /** @enum {string} */
            type?: "CLAUDE_CODE" | "CODEX" | "CODEX_CLOUD" | "API";
            location?: string;
            skills?: string[];
            model?: string;
        };
        Route: {
            id?: string;
            name?: string;
            executors?: components["schemas"]["Executor"][];
        };
        CautionChanges: {
            /** Format: double */
            percentile?: number;
            /** Format: double */
            startReserve?: number;
            /** Format: double */
            floor?: number;
            /** Format: double */
            protectedHours?: number;
        };
        PlanChanges: {
            name?: string;
            monthlyCost?: number;
            currency?: string;
            caution?: components["schemas"]["CautionChanges"];
        };
        Caution: {
            /** Format: double */
            percentile?: number;
            /** Format: double */
            startReserve?: number;
            /** Format: double */
            floor?: number;
            /** Format: double */
            protectedHours?: number;
        };
        Plan: {
            id?: string;
            provider?: string;
            name?: string;
            monthlyCost?: number;
            currency?: string;
            caution?: components["schemas"]["Caution"];
        };
        ExecutorChanges: {
            planId?: string;
            skills?: string[];
            model?: string;
        };
        SwitchRequest: {
            enabled: boolean;
        };
        SourceStatus: {
            collector?: string;
            source?: string;
            /** @enum {string} */
            state?: "OFF" | "UNKNOWN" | "ABSENT" | "WORKING" | "BROKEN";
            /** Format: date-time */
            lastGoodAt?: string;
            /** Format: date-time */
            brokenSince?: string;
            /** Format: int32 */
            failedAttempts?: number;
            lastError?: string;
            enabled?: boolean;
            collectorEnabled?: boolean;
        };
        UsageWindow: {
            id?: string;
            planId?: string;
            kind?: string;
            /** Format: int32 */
            lengthMinutes?: number;
            limitUnit?: string;
        };
        TaskEstimate: {
            taskId?: string;
            /** Format: double */
            percent?: number;
            /** Format: double */
            manualPercent?: number;
            learned?: boolean;
            /** Format: int32 */
            runsCounted?: number;
            /** Format: double */
            averageActualPercent?: number;
            basis?: string;
            source?: string;
        };
        PlanStatus: {
            plan?: components["schemas"]["Plan"];
            windows?: components["schemas"]["WindowStatus"][];
        };
        Status: {
            app?: string;
            version?: string;
            /** Format: int64 */
            pid?: number;
            configDir?: string;
            dataDir?: string;
            /** Format: date-time */
            lastTickAt?: string;
            plans?: components["schemas"]["PlanStatus"][];
        };
        WindowStatus: {
            windowId?: string;
            kind?: string;
            latest?: components["schemas"]["UsageSample"];
            forecast?: components["schemas"]["Forecast"];
        };
        Event: {
            /** Format: int64 */
            id?: number;
            /** Format: date-time */
            at?: string;
            type?: string;
            message?: string;
            /** Format: int64 */
            runId?: number;
            taskId?: string;
            actor?: string;
        };
    };
    responses: never;
    parameters: never;
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    record: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SampleRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["UsageSample"];
                };
            };
        };
    };
    list: {
        parameters: {
            query?: {
                status?: string;
                tier?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Task"][];
                };
            };
        };
    };
    create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["TaskRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Task"];
                };
            };
        };
    };
    runNow: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["RunNowRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Run"];
                };
            };
        };
    };
    resume: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Task"];
                };
            };
        };
    };
    pause: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Task"];
                };
            };
        };
    };
    cancel: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Task"];
                };
            };
        };
    };
    approve: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Task"];
                };
            };
        };
    };
    cancel_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Run"];
                };
            };
        };
    };
    resume_1: {
        parameters: {
            query?: never;
            header?: {
                "X-Gleaner-Client"?: string;
            };
            path?: never;
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["PauseRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["DispatchStatus"];
                };
            };
        };
    };
    pause_1: {
        parameters: {
            query?: never;
            header?: {
                "X-Gleaner-Client"?: string;
            };
            path?: never;
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["PauseRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["DispatchStatus"];
                };
            };
        };
    };
    mode: {
        parameters: {
            query?: never;
            header?: {
                "X-Gleaner-Client"?: string;
            };
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ModeRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["DispatchStatus"];
                };
            };
        };
    };
    claudeStatusLine: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "text/plain": string;
                };
            };
        };
    };
    one: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Task"];
                };
            };
        };
    };
    patch: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["TaskChanges"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Task"];
                };
            };
        };
    };
    patchRoute: {
        parameters: {
            query?: never;
            header?: {
                "X-Gleaner-Client"?: string;
            };
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RouteChanges"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Route"];
                };
            };
        };
    };
    patchPlan: {
        parameters: {
            query?: never;
            header?: {
                "X-Gleaner-Client"?: string;
            };
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PlanChanges"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Plan"];
                };
            };
        };
    };
    patchExecutor: {
        parameters: {
            query?: never;
            header?: {
                "X-Gleaner-Client"?: string;
            };
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ExecutorChanges"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Executor"];
                };
            };
        };
    };
    switchCollector: {
        parameters: {
            query?: never;
            header?: {
                "X-Gleaner-Client"?: string;
            };
            path: {
                collector: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SwitchRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["SourceStatus"][];
                };
            };
        };
    };
    switchSource: {
        parameters: {
            query?: never;
            header?: {
                "X-Gleaner-Client"?: string;
            };
            path: {
                collector: string;
                source: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SwitchRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["SourceStatus"][];
                };
            };
        };
    };
    windows: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["UsageWindow"][];
                };
            };
        };
    };
    samples: {
        parameters: {
            query?: {
                since?: string;
                limit?: number;
            };
            header?: never;
            path: {
                windowId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["UsageSample"][];
                };
            };
        };
    };
    history: {
        parameters: {
            query?: {
                since?: string;
                limit?: number;
            };
            header?: never;
            path: {
                windowId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Forecast"][];
                };
            };
        };
    };
    one_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TaskEstimate"];
                };
            };
        };
    };
    status: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Status"];
                };
            };
        };
    };
    list_1: {
        parameters: {
            query?: {
                limit?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Run"][];
                };
            };
        };
    };
    one_2: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Run"];
                };
            };
        };
    };
    transcript: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "text/plain": string;
                };
            };
        };
    };
    routes: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Route"][];
                };
            };
        };
    };
    latest: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Forecast"][];
                };
            };
        };
    };
    executors: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Executor"][];
                };
            };
        };
    };
    events: {
        parameters: {
            query?: {
                after?: number;
                limit?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Event"][];
                };
            };
        };
    };
    all: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TaskEstimate"][];
                };
            };
        };
    };
    status_1: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["DispatchStatus"];
                };
            };
        };
    };
    decisions: {
        parameters: {
            query?: {
                since?: string;
                runId?: number;
                limit?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["DispatchDecision"][];
                };
            };
        };
    };
    collectors: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["SourceStatus"][];
                };
            };
        };
    };
}
