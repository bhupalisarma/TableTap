import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { api } from "./api";
import type { RestaurantView } from "./types";

/** The signed-in staff member's restaurant (name for the headers). */
export function useRestaurant() {
  return useQuery({ queryKey: ["restaurant"], queryFn: () => api<RestaurantView>("/api/v1/restaurant") });
}

/** The current time, updated every `ms`, for ages like "9 min" and "2 minutes ago". */
export function useNow(ms = 15_000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), ms);
    return () => window.clearInterval(id);
  }, [ms]);
  return now;
}

/** Sets the page theme while mounted ("dark" or the light default). */
export function useTheme(theme: "dark" | "light") {
  useEffect(() => {
    const root = document.documentElement;
    if (theme === "dark") {
      root.dataset.theme = "dark";
    } else {
      delete root.dataset.theme;
    }
    return () => {
      delete root.dataset.theme;
    };
  }, [theme]);
}
