import { useQuery } from "@tanstack/react-query";
import { fetchCapacity, type NodeCapacity } from "./api";

export function useCapacity() {
  return useQuery({ queryKey: ["capacity"], queryFn: ({ signal }) => fetchCapacity(signal) });
}
export function capacityTotals(data?: NodeCapacity) {
  return data?.runners.reduce((sum, runner) => ({
    active: sum.active + runner.active, max: sum.max + runner.max,
  }), { active: 0, max: 0 });
}
