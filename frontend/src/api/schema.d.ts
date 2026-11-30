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
            source?: "OAUTH_USAGE" | "CLI" | "LOGS" | "OWN_RUNS" | "MANUAL";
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
            source?: "OAUTH_USAGE" | "CLI" | "LOGS" | "OWN_RUNS" | "MANUAL";
            note?: string;
        };
        UsageWindow: {
            id?: string;
            planId?: string;
            kind?: string;
            /** Format: int32 */
            lengthMinutes?: number;
            limitUnit?: string;
        };
        Plan: {
            id?: string;
            provider?: string;
            name?: string;
            monthlyCost?: number;
            currency?: string;
        };
        PlanStatus: {
            plan?: components["schemas"]["Plan"];
            windows?: components["schemas"]["WindowStatus"][];
        };
        Status: {
            /** Format: date-time */
            lastTickAt?: string;
            plans?: components["schemas"]["PlanStatus"][];
        };
        WindowStatus: {
            windowId?: string;
            kind?: string;
            latest?: components["schemas"]["UsageSample"];
        };
        Event: {
            /** Format: int64 */
            id?: number;
            /** Format: date-time */
            at?: string;
            type?: string;
            message?: string;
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
    events: {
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
                    "*/*": components["schemas"]["Event"][];
                };
            };
        };
    };
}
