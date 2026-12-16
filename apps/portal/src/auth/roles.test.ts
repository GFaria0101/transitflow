import { rolesFromAccessToken } from "./roles";

const encode = (claims: object) =>
  btoa(JSON.stringify(claims)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

describe("rolesFromAccessToken", () => {
  it("lê os perfis do realm", () => {
    const token = `h.${encode({ realm_access: { roles: ["passenger", "offline_access"] }, name: "Ana Água" })}.s`;
    expect(rolesFromAccessToken(token)).toEqual(["passenger", "offline_access"]);
  });

  it("devolve lista vazia para token ausente, malformado ou sem perfis", () => {
    expect(rolesFromAccessToken(undefined)).toEqual([]);
    expect(rolesFromAccessToken("nao-e-jwt")).toEqual([]);
    expect(rolesFromAccessToken("a.%%%.c")).toEqual([]);
    expect(rolesFromAccessToken(`h.${encode({ sub: "x" })}.s`)).toEqual([]);
  });
});
