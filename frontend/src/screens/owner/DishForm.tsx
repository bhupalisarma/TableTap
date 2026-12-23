import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { Link, useNavigate, useParams, useSearchParams } from "react-router";
import { Quiet } from "../../components/Quiet";
import { api } from "../../lib/api";
import { messageFor } from "../../lib/errors";
import { parseRupees, parseStock, rupeesText } from "../../lib/owner";
import type { ItemView } from "../../lib/types";
import { useOwnerMenu } from "./menuData";

type Type = "veg" | "non-veg" | "none";

/**
 * owner/03-add-or-edit-dish.html: "Edit dish", and "Add dish" (the same form, empty). Details, availability and
 * stock have separate endpoints, so saving an edit sends up to three requests; each one either applies or fails
 * with its own message.
 */
export function DishForm() {
  const { itemId } = useParams();
  const isNew = !itemId || itemId === "new";
  const [search] = useSearchParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { categories } = useOwnerMenu();
  const existing = useQuery({
    queryKey: ["owner", "menu", "item", itemId],
    queryFn: () => api<ItemView>(`/api/v1/menu/items/${itemId}`),
    enabled: !isNew,
  });

  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [section, setSection] = useState(search.get("section") ?? "");
  const [price, setPrice] = useState("");
  const [type, setType] = useState<Type>("none");
  const [available, setAvailable] = useState(true);
  const [stock, setStock] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const item = existing.data;
    if (item) {
      setName(item.name);
      setDescription(item.description ?? "");
      setSection(item.categoryId);
      setPrice(rupeesText(item.pricePaise));
      setType(item.veg === true ? "veg" : item.veg === false ? "non-veg" : "none");
      setAvailable(item.available);
      setStock(item.stock === null ? "" : String(item.stock));
    }
  }, [existing.data]);
  useEffect(() => {
    if (!section && categories.data?.length) {
      setSection(categories.data[0].id);
    }
  }, [categories.data, section]);

  if (!isNew && existing.isPending) {
    return <Quiet />;
  }
  if (!isNew && existing.isError) {
    return <p role="alert" className="o-alert">{messageFor(existing.error)}</p>;
  }

  const save = async () => {
    const pricePaise = parseRupees(price);
    const stockValue = parseStock(stock);
    if (!name.trim()) {
      return setError("Enter the dish's name.");
    }
    if (!section) {
      return setError("Choose a section. Add one on the menu screen first.");
    }
    if (pricePaise === null) {
      return setError("Enter the price in rupees, like 240.");
    }
    if (stockValue === undefined) {
      return setError("Stock is a whole number, or empty if you don't track it.");
    }
    const veg = type === "veg" ? true : type === "non-veg" ? false : null;
    const details = { categoryId: section, name: name.trim(), description: description.trim() || null, pricePaise };
    setSaving(true);
    setError(null);
    try {
      if (isNew) {
        await api<ItemView>("/api/v1/menu/items", { method: "POST",
          body: { ...details, available, ...(stockValue !== null ? { stock: stockValue } : {}), ...(veg !== null ? { veg } : {}) } });
      } else {
        const item = existing.data!;
        // "Not stated" clears the type (clearVeg, DR-039); veg and clearVeg are never sent together.
        await api<ItemView>(`/api/v1/menu/items/${item.id}`, { method: "PUT",
          body: { ...details, position: item.position, ...(veg !== null ? { veg } : item.veg !== null ? { clearVeg: true } : {}) } });
        if (available !== item.available) {
          await api(`/api/v1/menu/items/${item.id}/availability`, { method: "PUT", body: { available } });
        }
        if (stockValue === null && item.stock !== null) {
          await api(`/api/v1/menu/items/${item.id}/stock`, { method: "DELETE" });
        } else if (stockValue !== null && stockValue !== item.stock) {
          await api(`/api/v1/menu/items/${item.id}/stock`, { method: "PUT", body: { stock: stockValue } });
        }
      }
      await queryClient.invalidateQueries({ queryKey: ["owner", "menu"] });
      navigate("/owner/menu");
    } catch (e) {
      setError(messageFor(e));
      void queryClient.invalidateQueries({ queryKey: ["owner", "menu"] });
    } finally {
      setSaving(false);
    }
  };

  const typeButton = (value: Type, label: string) => {
    const pressed = type === value;
    const style: React.CSSProperties = pressed
      ? value === "veg" ? { border: "1px solid #3F7D3A", background: "#FFFFFF", color: "#2F5E2B", fontWeight: 500 }
        : value === "non-veg" ? { border: "1px solid #8E3F2B", background: "#FFFFFF", color: "#8E3F2B", fontWeight: 500 }
        : { border: "1px solid #6F5F54", background: "#FFFFFF", color: "#2B201A", fontWeight: 500 }
      : value === "none" ? { color: "#6F5F54" } : {};
    return <button type="button" className="o-toggle" aria-pressed={pressed} style={style} onClick={() => setType(value)}>{label}</button>;
  };

  return (
    <form style={{ maxWidth: 640, display: "flex", flexDirection: "column", gap: 20 }} onSubmit={(e) => {
      e.preventDefault();
      void save();
    }}>
      <Link to="/owner/menu" className="o-back">← Back to menu</Link>
      <h1 className="o-h1">{isNew ? "Add dish" : "Edit dish"}</h1>
      <div className="f"><label className="lb" htmlFor="dish-name">Name</label>
        <input className="in" id="dish-name" type="text" value={name} maxLength={100} required onChange={(e) => setName(e.target.value)} /></div>
      <div className="f"><label className="lb" htmlFor="dish-desc">Description <span style={{ fontWeight: 400, color: "#6F5F54" }}>(optional)</span></label>
        <textarea id="dish-desc" rows={2} className="in" style={{ height: "auto", padding: "12px 14px", resize: "vertical", lineHeight: 1.5 }}
          value={description} maxLength={500} onChange={(e) => setDescription(e.target.value)} /></div>
      <div style={{ display: "grid", gridTemplateColumns: "repeat(2, minmax(0, 1fr))", gap: 16 }}>
        <div className="f"><label className="lb" htmlFor="dish-section">Section</label>
          <select className="in" id="dish-section" value={section} onChange={(e) => setSection(e.target.value)}>
            {(categories.data ?? []).map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
          </select></div>
        <div className="f"><label className="lb" htmlFor="dish-price">Price (₹)</label>
          <input className="in" id="dish-price" type="text" inputMode="decimal" value={price} required onChange={(e) => setPrice(e.target.value)} /></div>
      </div>
      <fieldset style={{ border: "none", margin: 0, padding: 0 }}>
        <legend className="lb" style={{ padding: 0, marginBottom: 8 }}>Type</legend>
        <div style={{ display: "flex", gap: 8 }}>
          {typeButton("veg", "Veg")}{typeButton("non-veg", "Non-veg")}{typeButton("none", "Not stated")}
        </div>
      </fieldset>
      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "14px 16px", borderRadius: 14, background: "#FFFFFF", border: "1px solid #EAE0D4" }}>
        <div><p style={{ margin: 0, fontSize: 14, fontWeight: 500 }}>Available</p>
          <p style={{ margin: "2px 0 0", fontSize: 12, color: "#6F5F54" }}>Turn off to show it as sold out.</p></div>
        <button type="button" role="switch" className="o-switch" aria-checked={available} aria-label="Available" onClick={() => setAvailable((a) => !a)} />
      </div>
      <div className="f" style={{ maxWidth: 300 }}><label className="lb" htmlFor="dish-stock">Stock <span style={{ fontWeight: 400, color: "#6F5F54" }}>(optional)</span></label>
        <input className="in" id="dish-stock" type="text" inputMode="numeric" value={stock} aria-describedby="stock-help" onChange={(e) => setStock(e.target.value)} />
        <p id="stock-help" style={{ margin: 0, fontSize: 12, color: "#6F5F54" }}>Leave empty if you don't track stock.</p></div>
      {error && <p role="alert" className="o-alert">{error}</p>}
      <div style={{ display: "flex", gap: 10, marginTop: 6 }}>
        <button type="submit" className="o-btn" style={{ height: 48, padding: "0 24px" }} disabled={saving}>{isNew ? "Add dish" : "Save changes"}</button>
        <Link to="/owner/menu" className="o-btn o-btn-quiet" style={{ height: 48, padding: "0 22px" }}>Cancel</Link>
      </div>
    </form>
  );
}
