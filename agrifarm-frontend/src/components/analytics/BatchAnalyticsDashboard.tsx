"use client";

import React, { useState, useEffect, useCallback } from "react";
import {
  ResponsiveContainer,
  AreaChart,
  Area,
  BarChart,
  Bar,
  PieChart,
  Pie,
  Cell,
  LineChart,
  Line,
  XAxis,
  YAxis,
  CartesianGrid,
  Tooltip,
  ReferenceLine,
} from "recharts";
import {
  Plus,
  Scale,
  HeartPulse,
  Wheat,
  IndianRupee,
  TrendingUp,
  AlertTriangle,
  X,
  RefreshCw,
} from "lucide-react";
import { BACKEND_ORIGIN } from "@/lib/api-client";

export interface BatchAnalyticsSummary {
  batchId: string;
  batchCode: string;
  domain: "FISHERIES" | "POULTRY";
  status: string;
  startDate: string;
  initialStockCount: number;
  currentAliveCount: number;
  totalMortalityCount: number;
  initialAvgWeightGrams: number;
  latestAvgWeightGrams: number;
  initialBiomassKg: number;
  estimatedBiomassKg: number;
  totalWeightGainKg: number;
  totalFeedGivenKg: number;
  fcr: number | null;
  survivalRatePercent: number;
  mortalityRatePercent: number;
  totalBatchExpenseInr: number;
  costPerKgProducedInr: number | null;
  targetHarvestWeightGrams?: number | null;
  expectedMarketPricePerKg?: number | null;
  projectedRevenueInr: number;
  netProfitLossInr: number;
}

export interface FeedSeriesPoint {
  date: string;
  dailyFeedKg: number;
  cumulativeFeedKg: number;
  feedCostInr: number;
}

export interface ExpenseDatePoint {
  date: string;
  amountInr: number;
}

export interface FcrSeriesPoint {
  date: string;
  avgWeightGrams: number;
  estimatedBiomassKg: number;
  cumulativeFeedKg: number;
  weightGainKg: number;
  fcr: number | null;
}

export interface BatchAnalyticsPayload {
  summary: BatchAnalyticsSummary;
  feedSeries: FeedSeriesPoint[];
  expenseSeries: {
    byDate: ExpenseDatePoint[];
    byCategory: Record<string, number>;
  };
  fcrSeries: FcrSeriesPoint[];
}

export interface BatchAnalyticsFallbackSeed {
  batchId: string;
  batchCode: string;
  domain: "FISHERIES" | "POULTRY";
  startDate: string;
  initialCount: number;
  currentCount: number;
  initialAvgWeightGrams: number;
  latestAvgWeightGrams: number;
  totalFeedKg: number;
  expectedMarketPricePerKg?: number;
  feedHistory?: Array<{ date: string; rationKg: number; feedType?: string; costInr?: number }>;
  expenses?: Array<{ date: string; category: string; amountInr: number }>;
  samplings?: Array<{ date: string; avgWeightGrams: number }>;
}

interface BatchAnalyticsDashboardProps {
  batchId: string;
  domain: "FISHERIES" | "POULTRY";
  lang: "en" | "hi";
  fallbackSeed: BatchAnalyticsFallbackSeed;
  onDataUpdated?: () => void;
}

const PIE_COLORS = ["#0F5132", "#0d9488", "#d97706", "#2563eb", "#7c3aed", "#dc2626"];

const isUuid = (val: string) =>
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(val);

export function BatchAnalyticsDashboard({
  batchId,
  domain,
  lang,
  fallbackSeed,
  onDataUpdated,
}: BatchAnalyticsDashboardProps) {
  const [analytics, setAnalytics] = useState<BatchAnalyticsPayload | null>(null);
  const [loading, setLoading] = useState<boolean>(true);
  const [feedChartMode, setFeedChartMode] = useState<"daily" | "cumulative">("daily");

  // Quick-Log Modals
  const [activeLogModal, setActiveLogModal] = useState<"feed" | "mortality" | "sampling" | null>(null);
  const [submitting, setSubmitting] = useState<boolean>(false);
  const [logError, setLogError] = useState<string>("");

  const todayIso = new Date().toISOString().slice(0, 10);
  const [feedForm, setFeedForm] = useState({
    date: todayIso,
    feedType: domain === "FISHERIES" ? "Floating Pellets (28% CP)" : "Broiler Finisher Crumble",
    weightKg: "",
    costPerKg: "",
  });
  const [mortalityForm, setMortalityForm] = useState({
    date: todayIso,
    count: "",
    reason: "",
  });
  const [samplingForm, setSamplingForm] = useState({
    date: todayIso,
    avgBodyWeightGrams: "",
  });

  const buildLocalFallbackPayload = useCallback(
    (seed: BatchAnalyticsFallbackSeed): BatchAnalyticsPayload => {
      const initBio = Math.round(((seed.initialCount * seed.initialAvgWeightGrams) / 1000) * 100) / 100;
      const estBio = Math.round(((seed.currentCount * seed.latestAvgWeightGrams) / 1000) * 100) / 100;
      const gainKg = Math.round((estBio - initBio) * 100) / 100;

      const feedRows = seed.feedHistory || [];
      let totalFeed = feedRows.reduce((s, r) => s + (r.rationKg || 0), 0);
      if (totalFeed === 0 && seed.totalFeedKg > 0) totalFeed = seed.totalFeedKg;
      totalFeed = Math.round(totalFeed * 100) / 100;

      let cum = 0;
      const feedSeries: FeedSeriesPoint[] = feedRows.map((r) => {
        cum = Math.round((cum + (r.rationKg || 0)) * 100) / 100;
        return {
          date: r.date,
          dailyFeedKg: r.rationKg || 0,
          cumulativeFeedKg: cum,
          feedCostInr: r.costInr || 0,
        };
      });

      const expRows = seed.expenses || [];
      const totalExp = expRows.reduce((s, e) => s + (e.amountInr || 0), 0);
      const byCat: Record<string, number> = {};
      const byDateMap: Record<string, number> = {};
      for (const e of expRows) {
        const c = (e.category || "OTHER").toUpperCase();
        byCat[c] = (byCat[c] || 0) + (e.amountInr || 0);
        byDateMap[e.date] = (byDateMap[e.date] || 0) + (e.amountInr || 0);
      }

      const fcr = gainKg > 0 ? Math.round((totalFeed / gainKg) * 100) / 100 : null;
      const survival =
        seed.initialCount > 0 ? Math.round((seed.currentCount / seed.initialCount) * 10000) / 100 : 0;
      const mortalityRate = seed.initialCount > 0 ? Math.round((100 - survival) * 100) / 100 : 0;
      const price = seed.expectedMarketPricePerKg ?? (domain === "FISHERIES" ? 160 : 120);
      const revenue = Math.round(estBio * price * 100) / 100;
      const costPerKg = estBio > 0 ? Math.round((totalExp / estBio) * 100) / 100 : null;

      const fcrSeries: FcrSeriesPoint[] = (seed.samplings || []).map((sp) => {
        const sampleBio = Math.round(((seed.currentCount * sp.avgWeightGrams) / 1000) * 100) / 100;
        const g = Math.round((sampleBio - initBio) * 100) / 100;
        const cumToDate =
          feedSeries.filter((f) => f.date <= sp.date).slice(-1)[0]?.cumulativeFeedKg ?? totalFeed;
        return {
          date: sp.date,
          avgWeightGrams: sp.avgWeightGrams,
          estimatedBiomassKg: sampleBio,
          cumulativeFeedKg: cumToDate,
          weightGainKg: g,
          fcr: g > 0 ? Math.round((cumToDate / g) * 100) / 100 : null,
        };
      });

      return {
        summary: {
          batchId: seed.batchId,
          batchCode: seed.batchCode,
          domain: seed.domain,
          status: "ACTIVE",
          startDate: seed.startDate,
          initialStockCount: seed.initialCount,
          currentAliveCount: seed.currentCount,
          totalMortalityCount: Math.max(0, seed.initialCount - seed.currentCount),
          initialAvgWeightGrams: seed.initialAvgWeightGrams,
          latestAvgWeightGrams: seed.latestAvgWeightGrams,
          initialBiomassKg: initBio,
          estimatedBiomassKg: estBio,
          totalWeightGainKg: gainKg,
          totalFeedGivenKg: totalFeed,
          fcr,
          survivalRatePercent: survival,
          mortalityRatePercent: mortalityRate,
          totalBatchExpenseInr: totalExp,
          costPerKgProducedInr: costPerKg,
          expectedMarketPricePerKg: price,
          projectedRevenueInr: revenue,
          netProfitLossInr: Math.round((revenue - totalExp) * 100) / 100,
        },
        feedSeries,
        expenseSeries: {
          byDate: Object.entries(byDateMap)
            .sort(([a], [b]) => a.localeCompare(b))
            .map(([date, amountInr]) => ({ date, amountInr })),
          byCategory: byCat,
        },
        fcrSeries,
      };
    },
    [domain]
  );

  const loadAnalytics = useCallback(async () => {
    setLoading(true);
    if (!isUuid(batchId)) {
      setAnalytics(buildLocalFallbackPayload(fallbackSeed));
      setLoading(false);
      return;
    }

    try {
      const token = typeof window !== "undefined" ? localStorage.getItem("agrifarm_jwt") : null;
      const res = await fetch(`${BACKEND_ORIGIN}/api/batches/${batchId}/analytics`, {
        headers: token ? { Authorization: `Bearer ${token}` } : undefined,
      });
      if (res.ok) {
        const body = await res.json();
        if (body?.data?.summary) {
          setAnalytics(body.data as BatchAnalyticsPayload);
          setLoading(false);
          return;
        }
      }
    } catch {
      // fall back to local calculation
    }
    setAnalytics(buildLocalFallbackPayload(fallbackSeed));
    setLoading(false);
  }, [batchId, buildLocalFallbackPayload, fallbackSeed]);

  useEffect(() => {
    loadAnalytics();
  }, [loadAnalytics]);

  const handleQuickLogSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!activeLogModal) return;
    setSubmitting(true);
    setLogError("");

    const token = typeof window !== "undefined" ? localStorage.getItem("agrifarm_jwt") : null;
    if (isUuid(batchId)) {
      try {
        const endpoint =
          activeLogModal === "feed"
            ? `${BACKEND_ORIGIN}/api/batches/${batchId}/feed`
            : activeLogModal === "mortality"
            ? `${BACKEND_ORIGIN}/api/batches/${batchId}/mortality`
            : `${BACKEND_ORIGIN}/api/batches/${batchId}/sampling`;

        const payload =
          activeLogModal === "feed"
            ? {
                date: feedForm.date,
                feedType: feedForm.feedType,
                weightKg: Number(feedForm.weightKg),
                costPerKg: feedForm.costPerKg ? Number(feedForm.costPerKg) : null,
              }
            : activeLogModal === "mortality"
            ? {
                date: mortalityForm.date,
                count: Number(mortalityForm.count),
                reason: mortalityForm.reason,
              }
            : {
                date: samplingForm.date,
                avgBodyWeightGrams: Number(samplingForm.avgBodyWeightGrams),
              };

        const res = await fetch(endpoint, {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            ...(token ? { Authorization: `Bearer ${token}` } : {}),
          },
          body: JSON.stringify(payload),
        });

        if (!res.ok) {
          const errBody = await res.json().catch(() => null);
          throw new Error(errBody?.message || `HTTP ${res.status}`);
        }
        const body = await res.json();
        if (body?.data?.summary) {
          setAnalytics(body.data as BatchAnalyticsPayload);
        } else {
          await loadAnalytics();
        }
        setActiveLogModal(null);
        onDataUpdated?.();
        setSubmitting(false);
        return;
      } catch (err) {
        setLogError(
          err instanceof Error
            ? err.message
            : lang === "hi"
            ? "लॉग सहेजने में त्रुटि"
            : "Failed to save log"
        );
        setSubmitting(false);
        return;
      }
    }

    // Local-only fallback update when batch is stored in localStorage
    setAnalytics((prev) => {
      if (!prev) return prev;
      const next = structuredClone(prev);
      if (activeLogModal === "feed") {
        const kg = Number(feedForm.weightKg || 0);
        const cost = kg * Number(feedForm.costPerKg || 0);
        next.summary.totalFeedGivenKg = Math.round((next.summary.totalFeedGivenKg + kg) * 100) / 100;
        const lastCum = next.feedSeries.slice(-1)[0]?.cumulativeFeedKg || 0;
        next.feedSeries.push({
          date: feedForm.date,
          dailyFeedKg: kg,
          cumulativeFeedKg: Math.round((lastCum + kg) * 100) / 100,
          feedCostInr: cost,
        });
      } else if (activeLogModal === "mortality") {
        const dead = Number(mortalityForm.count || 0);
        next.summary.currentAliveCount = Math.max(0, next.summary.currentAliveCount - dead);
        next.summary.totalMortalityCount += dead;
        next.summary.survivalRatePercent =
          next.summary.initialStockCount > 0
            ? Math.round((next.summary.currentAliveCount / next.summary.initialStockCount) * 10000) / 100
            : 0;
        next.summary.mortalityRatePercent = Math.round((100 - next.summary.survivalRatePercent) * 100) / 100;
      } else if (activeLogModal === "sampling") {
        const avgG = Number(samplingForm.avgBodyWeightGrams || 0);
        next.summary.latestAvgWeightGrams = avgG;
        next.summary.estimatedBiomassKg =
          Math.round(((next.summary.currentAliveCount * avgG) / 1000) * 100) / 100;
        next.summary.totalWeightGainKg =
          Math.round((next.summary.estimatedBiomassKg - next.summary.initialBiomassKg) * 100) / 100;
        const sampleFcr =
          next.summary.totalWeightGainKg > 0
            ? Math.round((next.summary.totalFeedGivenKg / next.summary.totalWeightGainKg) * 100) / 100
            : null;
        next.summary.fcr = sampleFcr;
        next.fcrSeries.push({
          date: samplingForm.date,
          avgWeightGrams: avgG,
          estimatedBiomassKg: next.summary.estimatedBiomassKg,
          cumulativeFeedKg: next.summary.totalFeedGivenKg,
          weightGainKg: next.summary.totalWeightGainKg,
          fcr: sampleFcr,
        });
      }
      return next;
    });
    setActiveLogModal(null);
    setSubmitting(false);
  };

  const s = analytics?.summary;
  const idealFcr = domain === "FISHERIES" ? 1.5 : 1.7;
  const moderateFcr = domain === "FISHERIES" ? 2.0 : 2.1;

  const getFcrBadge = (fcrVal: number | null | undefined) => {
    if (fcrVal == null) {
      return {
        label: lang === "hi" ? "प्रतीक्षारत" : "Pending Gain",
        cls: "bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300",
      };
    }
    if (fcrVal <= idealFcr) {
      return {
        label: lang === "hi" ? "उत्तम (Optimal)" : "Optimal",
        cls: "bg-emerald-100 text-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-300",
      };
    }
    if (fcrVal <= moderateFcr) {
      return {
        label: lang === "hi" ? "मध्यम (Moderate)" : "Moderate",
        cls: "bg-amber-100 text-amber-800 dark:bg-amber-950/70 dark:text-amber-300",
      };
    }
    return {
      label: lang === "hi" ? "उच्च चेतावनी" : "High / Alert",
      cls: "bg-red-100 text-red-700 dark:bg-red-950/70 dark:text-red-300",
    };
  };

  const fcrBadge = getFcrBadge(s?.fcr);

  const pieData = Object.entries(analytics?.expenseSeries?.byCategory || {}).map(([name, value]) => ({
    name,
    value: Number(value || 0),
  }));

  return (
    <div className="space-y-5">
      {/* Action Header + Quick-Log Buttons */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h4 className="text-sm sm:text-base font-bold text-slate-900 dark:text-white flex items-center gap-2">
            <TrendingUp className="w-4 h-4 text-[#0F5132] dark:text-emerald-400" />
            <span>
              {lang === "hi"
                ? "बैच प्रदर्शन और वित्तीय विश्लेषण"
                : "Batch Operational & Financial Analytics"}
            </span>
          </h4>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => {
              setLogError("");
              setActiveLogModal("feed");
            }}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-semibold bg-[#0F5132] hover:bg-[#15803d] text-white transition-colors shadow-2xs"
          >
            <Plus className="w-3.5 h-3.5" />
            <span>{lang === "hi" ? "आहार दर्ज करें" : "Log Feed"}</span>
          </button>

          <button
            type="button"
            onClick={() => {
              setLogError("");
              setActiveLogModal("mortality");
            }}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-semibold bg-amber-600 hover:bg-amber-700 text-white transition-colors shadow-2xs"
          >
            <Plus className="w-3.5 h-3.5" />
            <span>{lang === "hi" ? "मृत्यु दर्ज करें" : "Log Mortality"}</span>
          </button>

          <button
            type="button"
            onClick={() => {
              setLogError("");
              setActiveLogModal("sampling");
            }}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-semibold bg-teal-700 hover:bg-teal-800 text-white transition-colors shadow-2xs"
          >
            <Plus className="w-3.5 h-3.5" />
            <span>{lang === "hi" ? "वजन नमूना दर्ज करें" : "Log Weight Sample"}</span>
          </button>

          <button
            type="button"
            onClick={loadAnalytics}
            title={lang === "hi" ? "रीफ्रेश करें" : "Refresh KPIs"}
            className="p-1.5 rounded-xl border border-slate-200 dark:border-emerald-800 text-slate-500 hover:text-[#0F5132] dark:text-slate-300"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? "animate-spin" : ""}`} />
          </button>
        </div>
      </div>

      {/* 1. Top KPI Summary Cards (6-Card Responsive Grid) */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3.5">
        {/* Total Feed Given */}
        <div className="p-4 rounded-2xl bg-slate-50 dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400">
            <span>{lang === "hi" ? "कुल दिया गया आहार" : "Total Feed Given"}</span>
            <Wheat className="w-4 h-4 text-emerald-700 dark:text-emerald-400" />
          </div>
          <div className="mt-1.5 text-xl font-black text-slate-900 dark:text-white">
            {s ? `${s.totalFeedGivenKg.toLocaleString("en-IN")} kg` : "—"}
          </div>
        </div>

        {/* FCR Ratio */}
        <div className="p-4 rounded-2xl bg-slate-50 dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400">
            <span>{lang === "hi" ? "FCR अनुपात" : "FCR Ratio"}</span>
            <span className={`px-2 py-0.5 rounded-full text-[10px] font-bold ${fcrBadge.cls}`}>
              {fcrBadge.label}
            </span>
          </div>
          <div className="mt-1.5 text-xl font-black text-slate-900 dark:text-white">
            {s?.fcr != null ? s.fcr.toFixed(2) : "—"}
          </div>
          <div className="text-[10px] text-slate-500 dark:text-slate-400 mt-0.5">
            {lang === "hi" ? `लक्ष्य <= ${idealFcr}` : `Target <= ${idealFcr}`}
          </div>
        </div>

        {/* Survival Rate & Alive Count */}
        <div className="p-4 rounded-2xl bg-slate-50 dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400">
            <span>{lang === "hi" ? "जीवित दर और संख्या" : "Survival Rate & Alive"}</span>
            <HeartPulse className="w-4 h-4 text-teal-600 dark:text-teal-400" />
          </div>
          <div className="mt-1.5 text-xl font-black text-slate-900 dark:text-white">
            {s ? `${s.survivalRatePercent}%` : "—"}
          </div>
          <div className="text-[10px] text-slate-500 dark:text-slate-400 mt-0.5">
            {s
              ? `${s.currentAliveCount.toLocaleString("en-IN")} / ${s.initialStockCount.toLocaleString("en-IN")} ${
                  lang === "hi" ? "जीवित" : "alive"
                }`
              : "—"}
          </div>
        </div>

        {/* Estimated Biomass */}
        <div className="p-4 rounded-2xl bg-slate-50 dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400">
            <span>{lang === "hi" ? "अनुमानित बायोमास" : "Estimated Biomass"}</span>
            <Scale className="w-4 h-4 text-blue-600 dark:text-blue-400" />
          </div>
          <div className="mt-1.5 text-xl font-black text-slate-900 dark:text-white">
            {s ? `${s.estimatedBiomassKg.toLocaleString("en-IN")} kg` : "—"}
          </div>
          <div className="text-[10px] text-slate-500 dark:text-slate-400 mt-0.5">
            {s
              ? `${lang === "hi" ? "औसत वजन" : "Avg"} ${s.latestAvgWeightGrams} g · +${s.totalWeightGainKg} kg`
              : "—"}
          </div>
        </div>

        {/* Total Expense & Cost/kg */}
        <div className="p-4 rounded-2xl bg-slate-50 dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400">
            <span>{lang === "hi" ? "कुल खर्च और लागत/किग्रा" : "Total Expense & Cost/kg"}</span>
            <IndianRupee className="w-4 h-4 text-amber-600 dark:text-amber-400" />
          </div>
          <div className="mt-1.5 text-xl font-black text-slate-900 dark:text-white">
            {s ? `₹${Number(s.totalBatchExpenseInr || 0).toLocaleString("en-IN")}` : "—"}
          </div>
          <div className="text-[10px] text-slate-500 dark:text-slate-400 mt-0.5">
            {s?.costPerKgProducedInr != null
              ? `₹${s.costPerKgProducedInr}/kg ${lang === "hi" ? "उत्पादन लागत" : "produced"}`
              : lang === "hi"
              ? "लागत/किग्रा प्रतीक्षारत"
              : "Cost/kg pending biomass"}
          </div>
        </div>

        {/* Projected Profit / Loss */}
        <div className="p-4 rounded-2xl bg-slate-50 dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400">
            <span>{lang === "hi" ? "अनुमानित लाभ / हानि" : "Projected Profit / Loss"}</span>
            <TrendingUp className="w-4 h-4 text-emerald-600 dark:text-emerald-400" />
          </div>
          <div
            className={`mt-1.5 text-xl font-black ${
              (s?.netProfitLossInr || 0) >= 0
                ? "text-emerald-700 dark:text-emerald-400"
                : "text-red-600 dark:text-red-400"
            }`}
          >
            {s
              ? `${s.netProfitLossInr >= 0 ? "+" : "-"}₹${Math.abs(s.netProfitLossInr).toLocaleString("en-IN")}`
              : "—"}
          </div>
          <div className="text-[10px] text-slate-500 dark:text-slate-400 mt-0.5">
            {s
              ? `${lang === "hi" ? "अनुमानित राजस्व" : "Rev"}: ₹${Number(s.projectedRevenueInr || 0).toLocaleString("en-IN")}`
              : "—"}
          </div>
        </div>
      </div>

      {/* 2. Interactive Charts Grid */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        {/* Feed Weight Given Chart */}
        <div className="p-4 rounded-2xl bg-white dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
            <h5 className="text-xs font-bold text-slate-800 dark:text-slate-200">
              {lang === "hi" ? "आहार वितरण ग्राफ़ (kg)" : "Total Feed Weight Given (kg)"}
            </h5>
            <div className="inline-flex rounded-lg border border-slate-200 dark:border-emerald-800 p-0.5 text-[11px]">
              <button
                type="button"
                onClick={() => setFeedChartMode("daily")}
                className={`px-2 py-1 rounded-md font-semibold transition-colors ${
                  feedChartMode === "daily"
                    ? "bg-[#0F5132] text-white"
                    : "text-slate-600 dark:text-slate-300"
                }`}
              >
                {lang === "hi" ? "दैनिक (kg)" : "Daily Feed (kg)"}
              </button>
              <button
                type="button"
                onClick={() => setFeedChartMode("cumulative")}
                className={`px-2 py-1 rounded-md font-semibold transition-colors ${
                  feedChartMode === "cumulative"
                    ? "bg-[#0F5132] text-white"
                    : "text-slate-600 dark:text-slate-300"
                }`}
              >
                {lang === "hi" ? "कुल संचयी (kg)" : "Cumulative Feed (kg)"}
              </button>
            </div>
          </div>

          {!analytics?.feedSeries || analytics.feedSeries.length === 0 ? (
            <div className="h-52 flex items-center justify-center text-xs text-slate-400 text-center px-4">
              {lang === "hi"
                ? "अभी कोई आहार लॉग नहीं है — अपनी पहली प्रविष्टि जोड़ें"
                : "No feed logs yet — add your first entry"}
            </div>
          ) : (
            <div className="h-52 w-full">
              <ResponsiveContainer width="100%" height="100%">
                <AreaChart data={analytics.feedSeries}>
                  <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                  <XAxis dataKey="date" tick={{ fontSize: 10 }} />
                  <YAxis tick={{ fontSize: 10 }} unit=" kg" />
                  <Tooltip formatter={(v) => [`${v} kg`, feedChartMode === "daily" ? "Daily Feed" : "Cumulative Feed"]} />
                  <Area
                    type="monotone"
                    dataKey={feedChartMode === "daily" ? "dailyFeedKg" : "cumulativeFeedKg"}
                    stroke="#0F5132"
                    fill="#10b98133"
                    strokeWidth={2}
                  />
                </AreaChart>
              </ResponsiveContainer>
            </div>
          )}
        </div>

        {/* FCR Trend Graph */}
        <div className="p-4 rounded-2xl bg-white dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <div className="flex items-center justify-between mb-3">
            <h5 className="text-xs font-bold text-slate-800 dark:text-slate-200">
              {lang === "hi" ? "FCR ट्रेंड (वजन नमूना अनुसार)" : "FCR Trend Across Sampling Dates"}
            </h5>
            <span className="text-[10px] font-semibold text-emerald-700 dark:text-emerald-400">
              {lang === "hi" ? `आदर्श <= ${idealFcr}` : `Ideal <= ${idealFcr}`}
            </span>
          </div>

          {!analytics?.fcrSeries || analytics.fcrSeries.length === 0 ? (
            <div className="h-52 flex items-center justify-center text-xs text-slate-400 text-center px-4">
              {lang === "hi"
                ? "FCR ट्रेंड देखने के लिए कम से कम एक वजन नमूना जोड़ें"
                : "No weight samples yet — log a weight sample to track FCR trend"}
            </div>
          ) : (
            <div className="h-52 w-full">
              <ResponsiveContainer width="100%" height="100%">
                <LineChart data={analytics.fcrSeries}>
                  <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                  <XAxis dataKey="date" tick={{ fontSize: 10 }} />
                  <YAxis tick={{ fontSize: 10 }} />
                  <Tooltip />
                  <ReferenceLine
                    y={idealFcr}
                    stroke="#16a34a"
                    strokeDasharray="4 4"
                    label={{ value: `Target ${idealFcr}`, position: "insideTopRight", fontSize: 10, fill: "#16a34a" }}
                  />
                  <Line type="monotone" dataKey="fcr" stroke="#d97706" strokeWidth={2.5} dot={{ r: 4 }} />
                </LineChart>
              </ResponsiveContainer>
            </div>
          )}
        </div>

        {/* Expense Breakdown Donut */}
        <div className="p-4 rounded-2xl bg-white dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <h5 className="text-xs font-bold text-slate-800 dark:text-slate-200 mb-3">
            {lang === "hi" ? "श्रेणी के अनुसार खर्च (₹)" : "Expense Breakdown by Category (₹)"}
          </h5>
          {pieData.length === 0 ? (
            <div className="h-52 flex items-center justify-center text-xs text-slate-400 text-center px-4">
              {lang === "hi"
                ? "इस बैच से जुड़ा कोई खर्च अभी दर्ज नहीं है"
                : "No batch-linked expenses recorded yet"}
            </div>
          ) : (
            <div className="h-52 w-full">
              <ResponsiveContainer width="100%" height="100%">
                <PieChart>
                  <Pie
                    data={pieData}
                    dataKey="value"
                    nameKey="name"
                    cx="50%"
                    cy="50%"
                    innerRadius={45}
                    outerRadius={75}
                    paddingAngle={3}
                  >
                    {pieData.map((_, idx) => (
                      <Cell key={idx} fill={PIE_COLORS[idx % PIE_COLORS.length]} />
                    ))}
                  </Pie>
                  <Tooltip formatter={(v) => `₹${Number(v).toLocaleString("en-IN")}`} />
                </PieChart>
              </ResponsiveContainer>
            </div>
          )}
        </div>

        {/* Expense Over Time Bar Chart */}
        <div className="p-4 rounded-2xl bg-white dark:bg-[#081a13] border border-slate-200/80 dark:border-emerald-900/50">
          <h5 className="text-xs font-bold text-slate-800 dark:text-slate-200 mb-3">
            {lang === "hi" ? "समय के अनुसार खर्च (₹)" : "Batch Spending Over Time (₹)"}
          </h5>
          {!analytics?.expenseSeries?.byDate || analytics.expenseSeries.byDate.length === 0 ? (
            <div className="h-52 flex items-center justify-center text-xs text-slate-400 text-center px-4">
              {lang === "hi"
                ? "खर्च ग्राफ़ के लिए बैच खर्च जोड़ें"
                : "No spending history yet — link expenses to this batch"}
            </div>
          ) : (
            <div className="h-52 w-full">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={analytics.expenseSeries.byDate}>
                  <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                  <XAxis dataKey="date" tick={{ fontSize: 10 }} />
                  <YAxis tick={{ fontSize: 10 }} />
                  <Tooltip formatter={(v) => `₹${Number(v).toLocaleString("en-IN")}`} />
                  <Bar dataKey="amountInr" fill="#2563eb" radius={[6, 6, 0, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}
        </div>
      </div>

      {/* 3. Quick-Log Modal (Feed / Mortality / Sampling) */}
      {activeLogModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-900/60 backdrop-blur-xs">
          <div className="w-full max-w-md rounded-2xl bg-white dark:bg-[#0c241a] border border-emerald-200 dark:border-emerald-800 shadow-2xl p-5 space-y-4">
            <div className="flex items-center justify-between pb-2 border-b border-slate-100 dark:border-emerald-900/50">
              <h4 className="text-sm font-bold text-slate-900 dark:text-white">
                {activeLogModal === "feed"
                  ? lang === "hi"
                    ? "दैनिक आहार दर्ज करें"
                    : "Log Feed"
                  : activeLogModal === "mortality"
                  ? lang === "hi"
                    ? "मृत्यु विवरण दर्ज करें"
                    : "Log Mortality"
                  : lang === "hi"
                  ? "वजन नमूना दर्ज करें"
                  : "Log Weight Sample"}
              </h4>
              <button
                type="button"
                onClick={() => setActiveLogModal(null)}
                className="p-1 rounded-lg text-slate-400 hover:text-slate-700 dark:hover:text-white"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {logError && (
              <div className="p-2.5 rounded-lg bg-red-50 border border-red-200 text-xs text-red-700 flex items-center gap-2">
                <AlertTriangle className="w-4 h-4 shrink-0" />
                <span>{logError}</span>
              </div>
            )}

            <form onSubmit={handleQuickLogSubmit} className="space-y-3 text-xs">
              {activeLogModal === "feed" && (
                <>
                  <div>
                    <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                      {lang === "hi" ? "दिनांक" : "Date"}
                    </label>
                    <input
                      type="date"
                      required
                      value={feedForm.date}
                      onChange={(e) => setFeedForm({ ...feedForm, date: e.target.value })}
                      className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                      {lang === "hi" ? "आहार प्रकार" : "Feed Type"}
                    </label>
                    <input
                      type="text"
                      required
                      value={feedForm.feedType}
                      onChange={(e) => setFeedForm({ ...feedForm, feedType: e.target.value })}
                      className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                    />
                  </div>
                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                        {lang === "hi" ? "मात्रा (kg) *" : "Weight (kg) *"}
                      </label>
                      <input
                        type="number"
                        required
                        min="0.1"
                        step="any"
                        value={feedForm.weightKg}
                        onChange={(e) => setFeedForm({ ...feedForm, weightKg: e.target.value })}
                        className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                      />
                    </div>
                    <div>
                      <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                        {lang === "hi" ? "लागत / किग्रा (₹)" : "Cost / kg (₹)"}
                      </label>
                      <input
                        type="number"
                        min="0"
                        step="any"
                        value={feedForm.costPerKg}
                        onChange={(e) => setFeedForm({ ...feedForm, costPerKg: e.target.value })}
                        className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                      />
                    </div>
                  </div>
                </>
              )}

              {activeLogModal === "mortality" && (
                <>
                  <div>
                    <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                      {lang === "hi" ? "दिनांक" : "Date"}
                    </label>
                    <input
                      type="date"
                      required
                      value={mortalityForm.date}
                      onChange={(e) => setMortalityForm({ ...mortalityForm, date: e.target.value })}
                      className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                      {lang === "hi" ? "मृत्यु संख्या *" : "Mortality Count *"}
                    </label>
                    <input
                      type="number"
                      required
                      min="1"
                      value={mortalityForm.count}
                      onChange={(e) => setMortalityForm({ ...mortalityForm, count: e.target.value })}
                      className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                      {lang === "hi" ? "संभावित कारण" : "Reason / Suspected Cause"}
                    </label>
                    <input
                      type="text"
                      value={mortalityForm.reason}
                      onChange={(e) => setMortalityForm({ ...mortalityForm, reason: e.target.value })}
                      placeholder={lang === "hi" ? "उदा. कम ऑक्सीजन / हीट स्ट्रेस" : "e.g., Low DO / Heat Stress"}
                      className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                    />
                  </div>
                </>
              )}

              {activeLogModal === "sampling" && (
                <>
                  <div>
                    <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                      {lang === "hi" ? "नमूना दिनांक" : "Sampling Date"}
                    </label>
                    <input
                      type="date"
                      required
                      value={samplingForm.date}
                      onChange={(e) => setSamplingForm({ ...samplingForm, date: e.target.value })}
                      className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                    />
                  </div>
                  <div>
                    <label className="block font-semibold text-slate-700 dark:text-slate-300 mb-1">
                      {lang === "hi" ? "औसत वजन (ग्राम) *" : "Avg Body Weight (grams) *"}
                    </label>
                    <input
                      type="number"
                      required
                      min="1"
                      step="any"
                      value={samplingForm.avgBodyWeightGrams}
                      onChange={(e) =>
                        setSamplingForm({ ...samplingForm, avgBodyWeightGrams: e.target.value })
                      }
                      className="w-full px-3 py-2 rounded-lg border border-slate-200 dark:border-emerald-800 bg-white dark:bg-[#071911] text-slate-900 dark:text-white"
                    />
                  </div>
                </>
              )}

              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setActiveLogModal(null)}
                  className="px-3 py-2 rounded-xl font-semibold text-slate-600 hover:bg-slate-100"
                >
                  {lang === "hi" ? "रद्द करें" : "Cancel"}
                </button>
                <button
                  type="submit"
                  disabled={submitting}
                  className="px-4 py-2 rounded-xl font-semibold bg-[#0F5132] hover:bg-[#15803d] text-white disabled:opacity-50"
                >
                  {submitting
                    ? lang === "hi"
                      ? "सहेजा जा रहा है..."
                      : "Saving..."
                    : lang === "hi"
                    ? "सहेजें"
                    : "Save Entry"}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
