import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { Quiet } from "../../components/Quiet";
import { api } from "../../lib/api";
import { messageFor } from "../../lib/errors";
import type { Page, SessionView, TableView } from "../../lib/types";

const QR_SIZE = 300;
const DOWNLOAD_SIZE = 1024;

/** A table's QR code from the backend (it needs the access token), shown from memory as an object URL. */
function QrImage({ table }: { table: TableView }) {
  const qr = useQuery({
    // The token is in the key: rotating it loads the new code.
    queryKey: ["owner", "tables", "qr", table.id, table.qrToken],
    queryFn: () => api<Blob>(`/api/v1/tables/${table.id}/qr.png?size=${QR_SIZE}`, { blob: true }),
    staleTime: Infinity,
  });
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => {
    if (!qr.data) {
      return;
    }
    const objectUrl = URL.createObjectURL(qr.data);
    setUrl(objectUrl);
    return () => URL.revokeObjectURL(objectUrl);
  }, [qr.data]);
  return url ? (
    <img src={url} width={150} height={150} alt={`QR code for ${table.label}`} style={{ alignSelf: "center", imageRendering: "pixelated" }} />
  ) : (
    <div style={{ width: 150, height: 150, alignSelf: "center", background: "#F8F2EA", borderRadius: 4 }} aria-label={`QR code for ${table.label} loading`} role="img" />
  );
}

async function downloadQr(table: TableView) {
  const blob = await api<Blob>(`/api/v1/tables/${table.id}/qr.png?size=${DOWNLOAD_SIZE}`, { blob: true });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = `${table.label.replace(/[^\w-]+/g, "-")}-qr.png`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/**
 * owner/06-tables-and-qr-codes.html. Free or seated comes from the open table sessions, fetched when the screen
 * opens and after each action (not pushed live: UI-SPEC 3).
 */
export function OwnerTables() {
  const queryClient = useQueryClient();
  const tables = useQuery({
    queryKey: ["owner", "tables", "list"],
    queryFn: async () => (await api<Page<TableView>>("/api/v1/tables?size=500")).items,
    refetchOnMount: "always",
  });
  const sessions = useQuery({
    queryKey: ["owner", "tables", "sessions"],
    queryFn: async () => (await api<Page<SessionView>>("/api/v1/table-sessions?status=OPEN&size=500")).items,
    refetchOnMount: "always",
  });
  const [confirm, setConfirm] = useState<{ id: string; action: "rotate" | "remove" } | null>(null);
  const [adding, setAdding] = useState(false);
  const [label, setLabel] = useState("");
  const [error, setError] = useState<string | null>(null);

  const refresh = () => void queryClient.invalidateQueries({ queryKey: ["owner", "tables"] });
  const handlers = {
    onSuccess: () => {
      setError(null);
      setConfirm(null);
    },
    onError: (e: unknown) => setError(messageFor(e)),
    onSettled: refresh,
  };
  const rotate = useMutation({ mutationFn: (id: string) => api(`/api/v1/tables/${id}/rotate-token`, { method: "POST" }), ...handlers });
  const remove = useMutation({ mutationFn: (id: string) => api(`/api/v1/tables/${id}`, { method: "DELETE" }), ...handlers });
  const add = useMutation({
    mutationFn: (name: string) => api<TableView>("/api/v1/tables", { method: "POST", body: { label: name } }),
    ...handlers,
    onSuccess: () => {
      setError(null);
      setAdding(false);
      setLabel("");
    },
  });
  const download = useMutation({ mutationFn: downloadQr, onError: (e) => setError(messageFor(e)) });

  const seated = (t: TableView) => (sessions.data ?? []).some((s) => s.tableId === t.id);

  return (
    <div className="o-page">
      <div className="o-head">
        <div>
          <h1 className="o-h1">Tables and QR codes</h1>
          <p className="o-sub">Print a code for each table. Rotating a code, or removing the table, stops the old code from working.</p>
        </div>
        <button type="button" className="o-btn" onClick={() => setAdding(true)}>Add table</button>
      </div>
      {error && <p role="alert" className="o-alert">{error}</p>}
      {tables.isPending ? <Quiet /> : tables.isError ? <p role="alert" className="o-alert">{messageFor(tables.error)}</p> : (
        <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fill, minmax(230px, 1fr))", gap: 16 }}>
          {adding && (
            // Not drawn: the new table's name, in a card of the same style.
            <form className="o-card" style={{ borderColor: "#B5543A", gap: 12 }} onSubmit={(e) => {
              e.preventDefault();
              if (label.trim()) {
                add.mutate(label.trim());
              }
            }}>
              <label htmlFor="table-label" style={{ fontSize: 15, fontWeight: 500 }}>New table</label>
              <input id="table-label" className="in" placeholder="Table 10" value={label} maxLength={40} autoFocus
                onChange={(e) => setLabel(e.target.value)} />
              <div style={{ display: "grid", gridTemplateColumns: "repeat(2, minmax(0, 1fr))", gap: 8, marginTop: "auto" }}>
                <button type="button" className="o-pill40" onClick={() => { setAdding(false); setLabel(""); }}>Cancel</button>
                <button type="submit" className="o-pill40 solid" disabled={add.isPending}>Add</button>
              </div>
            </form>
          )}
          {(tables.data ?? []).length === 0 && !adding && (
            <p style={{ margin: 0, fontSize: 14, color: "#6F5F54" }}>No tables yet. Add one to print its QR code.</p>
          )}
          {(tables.data ?? []).map((t) => {
            const isSeated = seated(t);
            const head = (
              <div style={{ display: "flex", justifyContent: "space-between", alignItems: "baseline" }}>
                <h2>{t.label}</h2>
                <span style={{ fontSize: 12, color: isSeated ? "#B5543A" : "#6F5F54" }}>{isSeated ? "Seated" : "Free"}</span>
              </div>
            );
            if (confirm?.id === t.id) {
              const rotating = confirm.action === "rotate";
              const pending = rotating ? rotate.isPending : remove.isPending;
              return (
                <article key={t.id} className="o-card" style={{ borderColor: "#B5543A", gap: 12 }}>
                  {head}
                  <p style={{ margin: 0, fontSize: 15, fontWeight: 500 }}>{rotating ? "Rotate this table's code?" : "Remove this table?"}</p>
                  <p style={{ margin: 0, fontSize: 13, lineHeight: 1.55, color: "#6F5F54" }}>
                    {rotating ? `The printed QR on ${t.label} will stop working. You'll need to print the new one.`
                      : `The printed QR on ${t.label} will stop working, and the table leaves your list.`}
                  </p>
                  <div style={{ display: "grid", gridTemplateColumns: "repeat(2, minmax(0, 1fr))", gap: 8, marginTop: "auto" }}>
                    <button type="button" className="o-pill40" onClick={() => setConfirm(null)}>Cancel</button>
                    <button type="button" className="o-pill40 solid" disabled={pending}
                      onClick={() => (rotating ? rotate.mutate(t.id) : remove.mutate(t.id))}>{rotating ? "Rotate" : "Remove"}</button>
                  </div>
                </article>
              );
            }
            return (
              <article key={t.id} className="o-card">
                {head}
                <QrImage table={t} />
                <div style={{ display: "grid", gridTemplateColumns: "repeat(2, minmax(0, 1fr))", gap: 8 }}>
                  <button type="button" className="o-pill40 dark" disabled={download.isPending && download.variables?.id === t.id}
                    onClick={() => download.mutate(t)}>Download PNG</button>
                  <button type="button" className="o-pill40 warn" onClick={() => setConfirm({ id: t.id, action: "rotate" })}>Rotate code</button>
                </div>
                {isSeated ? (
                  <p style={{ margin: 0, alignSelf: "center", fontSize: 12, color: "#7A6A5E" }}>Settle the bill to remove this table</p>
                ) : (
                  <button type="button" className="o-underline" style={{ alignSelf: "center" }}
                    onClick={() => setConfirm({ id: t.id, action: "remove" })}>Remove table</button>
                )}
              </article>
            );
          })}
        </div>
      )}
    </div>
  );
}
