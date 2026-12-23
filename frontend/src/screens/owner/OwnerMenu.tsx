import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link } from "react-router";
import { Quiet } from "../../components/Quiet";
import { api } from "../../lib/api";
import { messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import type { CategoryView, ItemView } from "../../lib/types";
import { useOwnerMenu } from "./menuData";

const UploadIcon = () => (
  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round"
    strokeLinejoin="round" aria-hidden="true"><path d="M12 15V4M7 9l5-5 5 5M5 20h14" /></svg>
);

/** owner/02-menu.html: one section at a time, with availability switches that diners see straight away. */
export function OwnerMenu() {
  const queryClient = useQueryClient();
  const { categories, items } = useOwnerMenu();
  const [chosen, setChosen] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [sectionName, setSectionName] = useState("");
  const [error, setError] = useState<string | null>(null);

  const refresh = () => void queryClient.invalidateQueries({ queryKey: ["owner", "menu"] });
  const availability = useMutation({
    mutationFn: (item: ItemView) => api<ItemView>(`/api/v1/menu/items/${item.id}/availability`,
      { method: "PUT", body: { available: !item.available } }),
    onSuccess: () => setError(null),
    onError: (e) => setError(messageFor(e)),
    onSettled: refresh,
  });
  const addSection = useMutation({
    mutationFn: (name: string) => api<CategoryView>("/api/v1/menu/categories",
      { method: "POST", body: { name, position: categories.data?.length ?? 0 } }),
    onSuccess: (created) => {
      setError(null);
      setAdding(false);
      setSectionName("");
      setChosen(created.id);
      refresh();
    },
    onError: (e) => setError(messageFor(e)),
  });

  const sections = categories.data ?? [];
  const current = sections.find((c) => c.id === chosen) ?? sections[0] ?? null;
  const dishes = (items.data ?? []).filter((i) => i.categoryId === current?.id);
  const count = (c: CategoryView) => (items.data ?? []).filter((i) => i.categoryId === c.id).length;

  return (
    <div className="o-page">
      <div className="o-head">
        <div>
          <h1 className="o-h1">Menu</h1>
          <p className="o-sub">Availability changes show on diners' phones straight away. Other edits show the next time their menu loads.</p>
        </div>
        <div style={{ display: "flex", gap: 10 }}>
          <Link to="/owner/menu/import" className="o-btn o-btn-outline"><UploadIcon />Import CSV</Link>
          <Link to={current ? `/owner/menu/new?section=${current.id}` : "/owner/menu/new"} className="o-btn">Add dish</Link>
        </div>
      </div>
      <div className="o-chips">
        {sections.map((c) => (
          <button key={c.id} type="button" className="o-chip" aria-pressed={current?.id === c.id}
            onClick={() => setChosen(c.id)}>{c.name} · {count(c)}</button>
        ))}
        {adding ? (
          // Not drawn: the new section's name, inline, in the same style.
          <form style={{ display: "flex", gap: 8, alignItems: "center" }} onSubmit={(e) => {
            e.preventDefault();
            if (sectionName.trim()) {
              addSection.mutate(sectionName.trim());
            }
          }}>
            <label htmlFor="new-section" className="sr-only">New section name</label>
            <input id="new-section" className="in" style={{ height: 36, width: 200, fontSize: 13 }} autoFocus
              placeholder="Section name" value={sectionName} maxLength={100} onChange={(e) => setSectionName(e.target.value)} />
            <button type="submit" className="o-chip" aria-pressed="true" disabled={addSection.isPending}>Add</button>
            <button type="button" className="o-chip" onClick={() => { setAdding(false); setSectionName(""); }}>Cancel</button>
          </form>
        ) : (
          <button type="button" className="o-chip o-chip-add" onClick={() => setAdding(true)}>+ Section</button>
        )}
      </div>
      {error && <p role="alert" className="o-alert">{error}</p>}
      {categories.isPending || items.isPending ? <Quiet /> : categories.isError || items.isError ? (
        <p role="alert" className="o-alert">{messageFor(categories.error ?? items.error)}</p>
      ) : sections.length === 0 ? (
        <p style={{ margin: 0, fontSize: 14, color: "#6F5F54" }}>No sections yet. Add a section, or import your menu from a CSV file.</p>
      ) : dishes.length === 0 ? (
        <p style={{ margin: 0, fontSize: 14, color: "#6F5F54" }}>No dishes in this section yet.</p>
      ) : (
        <div style={{ overflowX: "auto" }}>
          <table className="t" style={{ minWidth: 720 }}>
            <thead><tr>
              <th scope="col" style={{ width: "34%" }}>Dish</th>
              <th scope="col" style={{ width: "12%" }}>Price</th>
              <th scope="col" style={{ width: "12%" }}>Type</th>
              <th scope="col" style={{ width: "16%" }}>Available</th>
              <th scope="col" style={{ width: "14%" }}>Stock</th>
              <th scope="col" style={{ width: "12%" }}><span className="sr-only">Actions</span></th>
            </tr></thead>
            <tbody>
              {dishes.map((d) => (
                <tr key={d.id}>
                  <th scope="row" style={{ fontWeight: 400 }}>
                    <div className="brand" style={{ fontSize: 19 }}>{d.name}</div>
                    {d.description && <div style={{ fontSize: 12, color: "#6F5F54", marginTop: 2 }}>{d.description}</div>}
                  </th>
                  <td>{formatPaise(d.pricePaise)}</td>
                  <td>{d.veg === true ? <span style={{ color: "#2F5E2B" }}>Veg</span>
                    : d.veg === false ? <span style={{ color: "#8E3F2B" }}>Non-veg</span> : null}</td>
                  <td>
                    <button type="button" role="switch" className="o-switch" aria-checked={d.available}
                      aria-label={`${d.name} available`} disabled={availability.isPending && availability.variables?.id === d.id}
                      onClick={() => availability.mutate(d)} />
                    {!d.orderable && <span style={{ marginLeft: 8, fontSize: 12, color: "#8E3F2B" }}>Sold out</span>}
                  </td>
                  <td style={d.stock === null ? { color: "#6F5F54" } : undefined}>
                    {d.stock === null ? "Not tracked" : `${d.stock} left`}
                  </td>
                  <td style={{ textAlign: "right" }}>
                    <Link to={`/owner/menu/${d.id}`} style={{ fontSize: 13 }} aria-label={`Edit ${d.name}`}>Edit</Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
