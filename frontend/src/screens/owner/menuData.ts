import { useQuery } from "@tanstack/react-query";
import { api } from "../../lib/api";
import type { CategoryView, ItemView, Page } from "../../lib/types";

/** The owner's menu: sections in order and every dish with its stock (owner endpoints, up to 500 dishes). */
export function useOwnerMenu() {
  const categories = useQuery({
    queryKey: ["owner", "menu", "categories"],
    queryFn: async () => (await api<Page<CategoryView>>("/api/v1/menu/categories?size=200")).items,
  });
  const items = useQuery({
    queryKey: ["owner", "menu", "items"],
    queryFn: async () => (await api<Page<ItemView>>("/api/v1/menu/items?size=500&sort=position&sort=name")).items,
  });
  return { categories, items };
}
