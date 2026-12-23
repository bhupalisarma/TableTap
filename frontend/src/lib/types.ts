// API shapes, copied from the backend's records (the code is the source of truth). Money is in paise.

export type Role = "OWNER" | "KITCHEN" | "WAITER";
export type OrderStatus = "PLACED" | "ACCEPTED" | "PREPARING" | "READY" | "SERVED" | "REJECTED" | "CANCELLED";
export const ORDER_STATUSES: OrderStatus[] = ["PLACED", "ACCEPTED", "PREPARING", "READY", "SERVED", "REJECTED", "CANCELLED"];

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

// ---- identity ----
export interface StaffView {
  id: string;
  email: string;
  displayName: string;
  role: Role;
  active: boolean;
  restaurantId: string;
  createdAt: string;
}
export interface SessionResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  refreshToken: string;
  user: StaffView;
}
export interface InvitationPreview {
  email: string;
  role: Role;
  expiresAt: string;
  restaurantName: string | null;
}
export interface InvitationView {
  id: string;
  email: string;
  role: Role;
  status: "PENDING" | "ACCEPTED" | "REVOKED" | "EXPIRED";
  createdAt: string;
  expiresAt: string;
}
export interface OtpSentResponse {
  expiresInSeconds: number;
  resendAfterSeconds: number;
}
export interface DinerSessionResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  restaurantId: string;
  tableId: string;
  tableLabel: string;
}

// ---- catalog ----
export interface PublicTableView {
  restaurantName: string;
  tableLabel: string;
}
export interface RestaurantView {
  id: string;
  name: string;
  createdAt: string;
}
export interface TableView {
  id: string;
  label: string;
  createdAt: string;
  qrToken: string | null;
  qrUrl: string | null;
  tokenRotatedAt: string | null;
}
export interface MenuItem {
  id: string;
  name: string;
  description: string | null;
  pricePaise: number;
  available: boolean;
  veg: boolean | null;
}
export interface MenuCategory {
  id: string;
  name: string;
  items: MenuItem[];
}
export interface MenuView {
  restaurantName: string;
  version: number;
  categories: MenuCategory[];
}
export interface CategoryView {
  id: string;
  name: string;
  position: number;
}
export interface ItemView {
  id: string;
  categoryId: string;
  name: string;
  description: string | null;
  pricePaise: number;
  position: number;
  available: boolean;
  stock: number | null;
  orderable: boolean;
  veg: boolean | null;
  updatedAt: string;
}
export interface ImportError {
  row: number;
  column: string | null;
  code: string;
  message: string;
}
export interface ImportSummary {
  dishes: number;
  sectionsToCreate: string[];
  dishesToCreate: number;
  dishesToUpdate: number;
  dishesUnchanged: number;
}
export interface PreviewRow {
  row: number;
  section: string | null;
  name: string | null;
  description: string | null;
  pricePaise: number | null;
  veg: boolean | null;
  available: boolean | null;
  stock: number | null;
  action: "CREATE" | "UPDATE" | "UNCHANGED" | null;
  errors: ImportError[];
}
export interface ImportPreview {
  valid: boolean;
  errors: ImportError[];
  summary: ImportSummary;
  rows: PreviewRow[];
}

// ---- ordering ----
export interface OrderItem {
  itemId: string;
  name: string;
  unitPricePaise: number;
  quantity: number;
  note: string | null;
  lineTotalPaise: number;
}
export interface OrderView {
  id: string;
  number: number;
  sessionId: string;
  status: OrderStatus;
  totalPaise: number;
  placedAt: string;
  updatedAt: string;
  items: OrderItem[];
  placedByMe: boolean | null;
  history: unknown[] | null;
}
export interface OrderCounts {
  from: string | null;
  to: string | null;
  total: number;
  byStatus: Record<OrderStatus, number>;
}
export interface SessionView {
  id: string;
  tableId: string;
  tableLabel: string;
  status: "OPEN" | "CLOSED";
  openedAt: string;
  closedAt: string | null;
  diners: number;
}
export interface SessionDetailView {
  session: SessionView;
  orders: OrderView[];
}
export interface CallView {
  id: string;
  sessionId: string;
  tableId: string;
  tableLabel: string;
  note: string | null;
  status: "OPEN" | "ACKNOWLEDGED" | "CANCELLED";
  createdAt: string;
  acknowledgedAt: string | null;
}

// ---- billing ----
export type SplitMode = "NONE" | "EQUAL" | "BY_ITEMS";
export interface BillDiner {
  id: string;
  label: string;
  me: boolean;
}
export interface BillLine {
  orderItemId: number;
  orderId: string;
  name: string;
  quantity: number;
  unitPricePaise: number;
  lineTotalPaise: number;
  orderedBy: string;
  sharedBy: string[];
}
export interface BillShare {
  position: number;
  label: string;
  dinerId: string | null;
  amountPaise: number;
  me: boolean;
}
export interface BillView {
  billId: string;
  sessionId: string;
  tableId: string;
  tableLabel: string;
  status: "OPEN" | "PAID";
  requested: boolean;
  requestedAt: string | null;
  paidAt: string | null;
  totalPaise: number;
  ordersInProgress: number;
  splitMode: SplitMode;
  splitWays: number | null;
  splitVersion: number;
  diners: BillDiner[];
  lines: BillLine[];
  shares: BillShare[];
}
export interface BillSummary {
  billId: string;
  sessionId: string;
  tableId: string;
  tableLabel: string;
  status: "OPEN" | "PAID";
  requestedAt: string | null;
  totalPaise: number | null;
  paidAt: string | null;
  createdAt: string;
}
export interface ItemSharers {
  orderItemId: number;
  dinerIds: string[];
}

/** A realtime message: { type, eventId, occurredAt, data } (DR-014). */
export interface Push<T = Record<string, unknown>> {
  type: string;
  eventId: string;
  occurredAt: string;
  data: T;
}
