import { describe, expect, it } from "vitest";
import { resolveConfig } from "./config";

const fallback = {
  authority: "http://localhost:8180/realms/transitflow",
  clientId: "transitflow-portal",
  paymentCheckoutUrl: "http://localhost:8090/checkout",
  version: "dev",
};

describe("resolveConfig", () => {
  it("usa os endereços do ambiente quando existem", () => {
    const config = resolveConfig(
      { authority: "https://auth.exemplo.test/realms/transitflow", paymentCheckoutUrl: "https://pagamentos.exemplo.test/checkout" },
      fallback,
    );

    expect(config.authority).toBe("https://auth.exemplo.test/realms/transitflow");
    expect(config.paymentCheckoutUrl).toBe("https://pagamentos.exemplo.test/checkout");
    expect(config.clientId).toBe("transitflow-portal");
  });

  it("ignora valores vazios e a ausência do arquivo", () => {
    expect(resolveConfig({ authority: "", version: "" }, fallback)).toEqual(fallback);
    expect(resolveConfig(undefined, fallback)).toEqual(fallback);
  });
});
