import { describe, expect, it } from "vitest";
import { formatCountdown } from "./time";

describe("formatCountdown", () => {
  it("shows m:ss", () => {
    expect(formatCountdown(272)).toBe("4:32");
    expect(formatCountdown(42)).toBe("0:42");
    expect(formatCountdown(5)).toBe("0:05");
    expect(formatCountdown(0)).toBe("0:00");
    expect(formatCountdown(-3)).toBe("0:00");
    expect(formatCountdown(4.2)).toBe("0:05");
  });
});
