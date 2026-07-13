// Shapes shared between the Metrics shell and its tab components.

import type { MetricLinkInsight, ProjectionMethod, ScenarioRule } from "../../lib/extended-metrics";

// The insight-linkable metrics plus "compare", which is a tab only (never an
// insight target), so it isn't part of MetricLinkInsight.
export type MetricKind = MetricLinkInsight["metric"] | "compare";

/** A recorded forecast, compared against the actual once the month lands. */
export interface StoredProjection {
  targetMonth: string;
  method: ProjectionMethod;
  central: number;
  low: number;
  high: number;
  savedAt: string;
}

export interface SavedScenario {
  name: string;
  rules: ScenarioRule[];
}
