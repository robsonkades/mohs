import { useEffect, useId, useMemo, useRef, useState } from "react";
import { scaleLinear } from "d3-scale";
import { area, curveMonotoneX, line } from "d3-shape";
import type { ActivityHistory } from "../lib/api";

const localTime = new Intl.DateTimeFormat("pt-BR", { hour: "2-digit", minute: "2-digit" });
const numberFormat = new Intl.NumberFormat("pt-BR");
const axisFormat = new Intl.NumberFormat("pt-BR", { notation: "compact", maximumFractionDigits: 1 });
const height = 280;
const left = 42;
const right = 12;
const top = 12;
const bottom = height - 32;

function displayCount(value: number, complete: boolean) {
  return value !== 0 || complete ? numberFormat.format(value) : "Sem cobertura";
}

export function HistoryPlot({ data }: { data: ActivityHistory }) {
  const container = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(320);
  const [index, setIndex] = useState<number | null>(null);
  const id = useId();
  useEffect(() => {
    const element = container.current;
    if (!element) return;
    const resize = () => setWidth(Math.max(left + right + 1, element.clientWidth));
    resize();
    const observer = new ResizeObserver(resize);
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  const plot = useMemo(() => {
    const points = data.buckets;
    const x = scaleLinear([0, Math.max(1, points.length - 1)], [left, width - right]);
    const y = scaleLinear([0, Math.max(1, ...points.map(point => point.succeeded))], [bottom, top]).nice(3);
    const defined = (point: typeof points[number]) => point.complete || point.succeeded > 0;
    const stroke = line<typeof points[number]>().defined(defined).x((_, i) => x(i)).y(p => y(p.succeeded)).curve(curveMonotoneX);
    const fill = area<typeof points[number]>().defined(defined).x((_, i) => x(i)).y0(bottom).y1(p => y(p.succeeded)).curve(curveMonotoneX);
    const step = Math.max(1, Math.ceil(points.length / Math.max(2, Math.floor((width - left - right) / 74))));
    return { x, y, stroke: stroke(points) ?? "", fill: fill(points) ?? "", step };
  }, [data.buckets, width]);
  const points = data.buckets;
  const selected = index !== null ? points[index] : undefined;
  const description = selected ? localTime.format(Date.parse(selected.start)) + " · Concluídas " + displayCount(selected.succeeded, selected.complete)
    + " · Falhas " + displayCount(selected.failed, selected.complete) : "";
  return <div ref={container} className="relative mt-4 h-[280px] w-full">
    <svg className="block h-full w-full rounded focus-visible:outline-2 focus-visible:outline-primary" role="img" tabIndex={0}
      aria-label="Concluídas e falhas por intervalo" aria-describedby={id + "-help"} viewBox={`0 0 ${width} ${height}`}
      onPointerMove={event => {
        const bounds = event.currentTarget.getBoundingClientRect();
        const x = (event.clientX - bounds.left) * width / bounds.width;
        setIndex(Math.max(0, Math.min(points.length - 1, Math.round(plot.x.invert(x)))));
      }} onPointerLeave={() => setIndex(null)} onBlur={() => setIndex(null)}
      onKeyDown={event => {
        if (event.key === "Escape") { setIndex(null); return; }
        if (!["ArrowLeft", "ArrowRight", "Home", "End"].includes(event.key)) return;
        event.preventDefault();
        const last = points.length - 1;
        if (event.key === "Home") setIndex(0);
        else if (event.key === "End") setIndex(last);
        else setIndex(current => Math.max(0, Math.min(last, (current ?? (event.key === "ArrowRight" ? -1 : last + 1)) + (event.key === "ArrowRight" ? 1 : -1))));
      }}>
      <defs><linearGradient id={id + "-fill"} x2="0" y2="1">
        <stop offset="0%" stopColor="var(--primary)" stopOpacity={0.13} />
        <stop offset="100%" stopColor="var(--primary)" stopOpacity={0.01} />
      </linearGradient></defs>
      {plot.y.ticks(3).filter(Number.isInteger).map(tick => <g key={tick}>
        <line x1={left} x2={width-right} y1={plot.y(tick)} y2={plot.y(tick)} stroke="var(--border)" strokeDasharray="3 5" />
        <text x={left-8} y={plot.y(tick)+4} textAnchor="end" fill="var(--muted-foreground)" fontSize={11}>{axisFormat.format(tick)}</text>
      </g>)}
      {points.map((point, i) => i % plot.step === 0 && <text key={point.start} x={plot.x(i)} y={height-8}
        textAnchor="middle" fill="var(--muted-foreground)" fontSize={11}>{localTime.format(Date.parse(point.start))}</text>)}
      <path d={plot.fill} fill={`url(#${id}-fill)`} />
      <path d={plot.stroke} fill="none" stroke="var(--primary)" strokeWidth={2.1} />
      {selected && index !== null && <g>
        <line x1={plot.x(index)} x2={plot.x(index)} y1={top} y2={bottom} stroke="var(--muted-foreground)" strokeDasharray="3 4" />
        {(selected.complete || selected.succeeded > 0) && <circle cx={plot.x(index)} cy={plot.y(selected.succeeded)} r={4} fill="var(--primary)" stroke="white" strokeWidth={2} />}
      </g>}
    </svg>
    <span id={id + "-help"} className="sr-only">Use as setas para consultar um intervalo. Início e Fim selecionam os extremos.</span>
    <span className="sr-only" aria-live="polite">{description}</span>
    {selected && <div aria-hidden className="pointer-events-none absolute top-1 rounded-lg border bg-card px-3 py-2 text-xs shadow-sm"
      style={index !== null && plot.x(index) > width / 2 ? { left } : { right }}>
      <strong>{localTime.format(Date.parse(selected.start))}</strong>
      <p>Concluídas · {displayCount(selected.succeeded, selected.complete)}</p><p>Falhas · {displayCount(selected.failed, selected.complete)}</p>
    </div>}
  </div>;
}
