import { useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { Link } from "react-router";
import { api } from "../../lib/api";
import { ApiError, messageFor } from "../../lib/errors";
import { formatPaise } from "../../lib/money";
import { importDoneLine, plural, rowsText } from "../../lib/owner";
import type { ImportError, ImportPreview, ImportSummary, PreviewRow } from "../../lib/types";

const COLUMNS = ["section", "name", "description", "price", "veg", "available"];
const RED = "#8E3F2B";

const FileIcon = () => (
  <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#6F5F54" strokeWidth="1.5" strokeLinecap="round"
    strokeLinejoin="round" aria-hidden="true"><path d="M14 3H6v18h12V7z" /><path d="M14 3v4h4" /></svg>
);
const DoneIcon = () => (
  <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#2F5E2B" strokeWidth="1.5" strokeLinecap="round"
    strokeLinejoin="round" aria-hidden="true" style={{ flex: "none" }}><path d="M5 12l4 4 10-10" /></svg>
);

/**
 * owner/04-csv-import.html and 05-import-done.html. The file is previewed first (nothing saved), kept in memory,
 * and sent again unchanged on confirm.
 */
export function MenuImport() {
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<ImportPreview | null>(null);
  const [done, setDone] = useState<ImportSummary | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const choose = async (chosen: File | null) => {
    if (!chosen) {
      return;
    }
    setFile(chosen);
    setPreview(null);
    setDone(null);
    setError(null);
    setBusy(true);
    try {
      setPreview(await api<ImportPreview>("/api/v1/menu/import/preview", { method: "POST", body: chosen }));
    } catch (e) {
      setError(messageFor(e));
    } finally {
      setBusy(false);
      if (input.current) {
        // Choosing the same file again (after fixing it) fires a new change.
        input.current.value = "";
      }
    }
  };

  const confirm = async () => {
    if (!file) {
      return;
    }
    setBusy(true);
    setError(null);
    try {
      setDone(await api<ImportSummary>("/api/v1/menu/import", { method: "POST", body: file }));
      void queryClient.invalidateQueries({ queryKey: ["owner", "menu"] });
    } catch (e) {
      if (e instanceof ApiError && e.code === "MENU_IMPORT_INVALID") {
        // The file is checked again on confirm: show the new preview.
        setPreview(await api<ImportPreview>("/api/v1/menu/import/preview", { method: "POST", body: file }).catch(() => preview));
      }
      setError(messageFor(e));
    } finally {
      setBusy(false);
    }
  };

  const fileInput = (
    <input ref={input} type="file" accept=".csv,text/csv" className="sr-only" id="csv-file" aria-label="CSV file"
      onChange={(e) => void choose(e.target.files?.[0] ?? null)} />
  );

  if (done && file) {
    return (
      <div className="o-page">
        <Link to="/owner/menu" className="o-back">← Back to menu</Link>
        <div role="status" style={{ padding: 28, borderRadius: 18, background: "#E3EEDC", border: "1px solid #C2D8B6", display: "flex", gap: 16, alignItems: "flex-start" }}>
          <DoneIcon />
          <div>
            <h1 className="o-h1" style={{ fontSize: 40 }}>Menu imported</h1>
            <p style={{ margin: "10px 0 0", fontSize: 15, color: "#2B201A" }}>{importDoneLine(done)}</p>
            <p style={{ margin: "6px 0 0", fontSize: 13, color: "#2F5E2B" }}>from {file.name}, all {plural(done.dishes, "row", "rows")}</p>
          </div>
        </div>
        <div style={{ display: "flex", gap: 10 }}>
          <Link to="/owner/menu" className="o-btn o-btn-48">Go to menu</Link>
          <button type="button" className="o-btn o-btn-48 o-btn-quiet" onClick={() => {
            setDone(null);
            setPreview(null);
            setFile(null);
          }}>Import another file</button>
        </div>
      </div>
    );
  }

  const rows = preview?.rows ?? [];
  const bad = rows.filter((r) => r.errors.length > 0);
  const fileErrors = (preview?.errors ?? []).filter((e) => e.row <= 1 && !rows.some((r) => r.row === e.row));

  return (
    <div className="o-page">
      <Link to="/owner/menu" className="o-back">← Back to menu</Link>
      <div>
        <h1 className="o-h1">Import from CSV</h1>
        <p className="o-sub">Check the rows below. Nothing is added until you confirm.</p>
      </div>
      <section aria-labelledby="fmt" style={{ padding: 18, borderRadius: 16, background: "#FFFFFF", border: "1px solid #EAE0D4", display: "flex", flexDirection: "column", gap: 12 }}>
        <div style={{ display: "flex", flexWrap: "wrap", gap: 12, alignItems: "baseline", justifyContent: "space-between" }}>
          <h2 id="fmt" style={{ margin: 0, fontSize: 15, fontWeight: 500 }}>File format</h2>
          <a href="/cafe-aroma-menu.csv" download="cafe-aroma-menu.csv" style={{ fontSize: 13 }}>Download sample CSV</a>
        </div>
        <div style={{ display: "flex", flexWrap: "wrap", gap: 6 }}>
          {COLUMNS.map((c) => <code key={c} className="o-code">{c}</code>)}
          <code className="o-code">stock <span style={{ color: "#6F5F54" }}>(optional)</span></code>
        </div>
        <p style={{ margin: 0, fontSize: 13, lineHeight: 1.6, color: "#6F5F54" }}>
          First row is the column names. Price in rupees, like 240. Veg and available are yes or no. Up to 500 rows and 256 KB.
          Dishes already on your menu are matched by section and name and updated, not duplicated.
        </p>
      </section>
      {fileInput}
      {!file ? (
        <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", gap: 14, padding: "16px 18px", borderRadius: 16, background: "#F3EBE1" }}>
          <FileIcon />
          <span style={{ fontSize: 14, color: "#6F5F54" }}>No file chosen yet.</span>
          <button type="button" className="o-btn" style={{ marginLeft: "auto" }} onClick={() => input.current?.click()}>Choose a CSV file</button>
        </div>
      ) : (
        <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", gap: 14, padding: "16px 18px", borderRadius: 16, background: "#F3EBE1" }}>
          <FileIcon />
          <span style={{ fontSize: 14, fontWeight: 500 }}>{file.name}</span>
          <span style={{ fontSize: 13, color: "#6F5F54" }}>
            {busy && !preview ? "Checking…" : preview ? `${plural(rows.length, "row", "rows")} · ${rows.length - bad.length} ready · ${bad.length} need fixing` : ""}
          </span>
          <button type="button" className="link-button" style={{ marginLeft: "auto", fontSize: 13, fontWeight: 400, minHeight: 0 }}
            onClick={() => input.current?.click()}>Choose another file</button>
        </div>
      )}
      {error && <p role="alert" className="o-alert">{error}</p>}
      {fileErrors.length > 0 && (
        <div role="alert" className="o-alert">{fileErrors.map((e, i) => <div key={i}>{e.message}</div>)}</div>
      )}
      {preview && rows.length > 0 && (
        <div style={{ overflowX: "auto" }}>
          <table className="t t-12" style={{ minWidth: 720 }}>
            <thead><tr>
              <th scope="col" style={{ width: "8%" }}>Row</th>
              <th scope="col" style={{ width: "26%" }}>Dish</th>
              <th scope="col" style={{ width: "18%" }}>Section</th>
              <th scope="col" style={{ width: "12%" }}>Price</th>
              <th scope="col" style={{ width: "10%" }}>Type</th>
              <th scope="col" style={{ width: "26%" }}>Status</th>
            </tr></thead>
            <tbody>{rows.map((r) => <Row key={r.row} row={r} />)}</tbody>
          </table>
        </div>
      )}
      {preview && (
        <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", gap: 12 }}>
          <button type="button" className="o-btn o-btn-48" disabled={!preview.valid || busy} onClick={() => void confirm()}>
            Import {plural(preview.valid ? preview.summary.dishes : rows.length, "dish", "dishes")}
          </button>
          {!preview.valid && bad.length > 0 && (
            <span style={{ fontSize: 13, color: "#6F5F54" }}>Fix {rowsText(bad.map((r) => r.row))} in your file, then choose it again.</span>
          )}
        </div>
      )}
    </div>
  );
}

function Row({ row }: { row: PreviewRow }) {
  const has = (column: string) => row.errors.some((e: ImportError) => e.column === column);
  const red = (column: string) => (has(column) ? { color: RED } : undefined);
  const failed = row.errors.length > 0;
  return (
    <tr style={failed ? { background: "#FBEFEA" } : undefined}>
      <td style={{ color: failed ? RED : "#6F5F54" }}>{row.row}</td>
      <th scope="row" style={{ fontWeight: 500, ...red("name") }}>{row.name ?? "—"}</th>
      <td style={red("section")}>{row.section ?? "—"}</td>
      <td style={red("price")}>{row.pricePaise === null ? "—" : formatPaise(row.pricePaise)}</td>
      <td style={red("veg")}>{row.veg === true ? "Veg" : row.veg === false ? "Non-veg" : has("veg") ? "—" : ""}</td>
      <td style={{ color: failed ? RED : "#2F5E2B" }}>{failed ? row.errors[0].message : "Ready"}</td>
    </tr>
  );
}
