import { useId } from "react";
import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { activityData } from "./data";

type ActivityRange = "1h" | "6h" | "24h";
type ActivityPoint = { label: string; completed: number; failed: number };

const numberFormat = new Intl.NumberFormat("pt-BR");
const axisFormat = new Intl.NumberFormat("pt-BR", { notation: "compact", maximumFractionDigits: 1 });
const rangeLabel: Record<ActivityRange, string> = {
  "1h": "Última hora",
  "6h": "Últimas 6 horas",
  "24h": "Últimas 24 horas",
};

function ActivityTooltip({ point }: { point: ActivityPoint }) {
  return (
    <div className="mp-chart-tooltip" style={{
      minWidth: 176,
      padding: "12px 14px",
      border: "1px solid #e1e6ed",
      borderRadius: 8,
      background: "#fff",
      color: "#17202e",
      boxShadow: "0 8px 24px rgb(21 35 58 / 8%)",
      fontSize: 12,
    }}>
      <p style={{ margin: "0 0 10px", fontWeight: 600 }}>{point.label}</p>
      <dl style={{ display: "grid", gridTemplateColumns: "1fr auto", columnGap: 24, rowGap: 7, margin: 0 }}>
        <dt style={{ color: "#526176" }}>Concluídas</dt>
        <dd style={{ margin: 0, color: "#2457d6", fontFamily: "'JetBrains Mono', monospace", fontVariantNumeric: "tabular-nums" }}>{numberFormat.format(point.completed)}</dd>
        <dt style={{ color: "#526176" }}>Falhas</dt>
        <dd style={{ margin: 0, color: point.failed > 0 ? "#a34a12" : "#526176", fontFamily: "'JetBrains Mono', monospace", fontVariantNumeric: "tabular-nums" }}>{numberFormat.format(point.failed)}</dd>
      </dl>
    </div>
  );
}

/** A single count scale keeps low-volume failures from looking like a second workload. */
export function ActivityPlot({ range }: { range: ActivityRange }) {
  const id = useId().replace(/[^a-zA-Z0-9_-]/g, "");
  const gradientId = `mp-activity-${id}`;
  const captionId = `mp-activity-caption-${id}`;
  const data = activityData[range];
  const failures = data.reduce((total, point) => total + point.failed, 0);

  return (
    <figure className="mp-chart" aria-labelledby={captionId} style={{ margin: 0, minWidth: 0 }}>
      <figcaption id={captionId} className="mp-chart-legend" style={{
        display: "flex",
        flexWrap: "wrap",
        alignItems: "center",
        columnGap: 20,
        rowGap: 8,
        marginBottom: 14,
        color: "#5d697b",
        fontSize: 12,
      }}>
        <span style={{ display: "inline-flex", alignItems: "center", gap: 7 }}>
          <span aria-hidden="true" style={{ width: 16, height: 2, borderRadius: 1, background: "#2457d6" }} />
          Concluídas
        </span>
        <span>Falhas no período <strong style={{ marginLeft: 5, color: failures > 0 ? "#a34a12" : "#526176", fontWeight: 500, fontVariantNumeric: "tabular-nums" }}>{numberFormat.format(failures)}</strong></span>
        <span style={{ marginLeft: "auto", color: "#647084" }}>{rangeLabel[range]}</span>
      </figcaption>

      <div style={{ width: "100%", height: 280, minWidth: 0 }}>
        <ResponsiveContainer width="100%" height="100%" minWidth={0}>
          <AreaChart data={data} accessibilityLayer aria-label={`Execuções concluídas por intervalo. ${rangeLabel[range]}.`} margin={{ top: 12, right: 12, bottom: 0, left: 0 }}>
            <defs>
              <linearGradient id={gradientId} x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor="#2457d6" stopOpacity={0.13} />
                <stop offset="100%" stopColor="#2457d6" stopOpacity={0.01} />
              </linearGradient>
            </defs>
            <CartesianGrid vertical={false} stroke="#e9ecf1" strokeDasharray="3 5" />
            <XAxis dataKey="label" axisLine={false} tickLine={false} tickMargin={12} minTickGap={48} height={34} tick={{ fill: "#6b7280", fontSize: 11 }} />
            <YAxis axisLine={false} tickLine={false} tickMargin={10} width={42} allowDecimals={false} tickCount={4} domain={[0, "auto"]} tickFormatter={(value: number) => axisFormat.format(value)} tick={{ fill: "#6b7280", fontSize: 11 }} />
            <Tooltip
              cursor={{ stroke: "#b9c5d7", strokeWidth: 1, strokeDasharray: "3 4" }}
              isAnimationActive={false}
              content={({ active, payload }) => {
                const point = payload[0]?.payload as ActivityPoint | undefined;
                return active && point ? <ActivityTooltip point={point} /> : null;
              }}
            />
            <Area name="Concluídas" type="monotone" dataKey="completed" stroke="#2457d6" strokeWidth={2.1} fill={`url(#${gradientId})`} dot={false} activeDot={{ r: 4, stroke: "#fff", strokeWidth: 2, fill: "#2457d6" }} isAnimationActive={false} />
          </AreaChart>
        </ResponsiveContainer>
      </div>
      <p className="mp-chart-note" style={{ margin: "10px 0 0", color: "#647084", fontSize: 11, lineHeight: 1.6 }}>
        Execuções por intervalo. Passe sobre o gráfico ou use as setas com o gráfico em foco para consultar os valores.
      </p>
    </figure>
  );
}
