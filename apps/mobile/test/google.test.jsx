import React from "react";
import { fireEvent, render, screen } from "@testing-library/react-native";
import { AppShell } from "../App";
import { GoogleSignin } from "@react-native-google-signin/google-signin";

jest.mock("@react-native-google-signin/google-signin", () => ({
  GoogleSignin: { configure: jest.fn(), hasPlayServices: jest.fn(), signIn: jest.fn() },
  isSuccessResponse: response => response.type === "success",
}));
jest.mock("../src/features/auth/google", () => {
  process.env.EXPO_PUBLIC_GOOGLE_CLIENT_ID = "test-client";
  return jest.requireActual("../src/features/auth/google");
});

test("cancellation, verified profile, and clearing the signed-in account", async () => {
  const auth = {
    restore: async () => null,
    login: jest.fn(async () => "test-access"),
    logout: jest.fn(async () => {}),
  };
  const fetch = jest.spyOn(global, "fetch").mockImplementation(async (url, init) => {
    expect(init.headers.Authorization).toBe("Bearer test-access");
    return { ok: true, json: async () => url.endsWith("/me")
      ? { id: "one", name: "Tester", email: "fixture@example.invalid" } : { items: [] } };
  });
  try {
    GoogleSignin.signIn.mockResolvedValueOnce({ type: "cancelled" })
      .mockResolvedValueOnce({ type: "success", data: { idToken: "fixture" } });
    render(<AppShell auth={auth} />);
    fireEvent.press(await screen.findByText("Continue with Google"));
    await screen.findByText("Continue with Google");
    expect(auth.login).not.toHaveBeenCalled();
    expect(GoogleSignin.signIn).toHaveBeenCalledTimes(1);
    fireEvent.press(await screen.findByText("Continue with Google"));
    fireEvent.press(await screen.findByText("My profile"));
    expect(auth.login).toHaveBeenCalledTimes(1);
    expect(auth.login).toHaveBeenCalledWith("fixture");
    expect(screen.getByText("fixture@example.invalid")).toBeTruthy();
    fireEvent.press(screen.getByText("Sign out"));
    await screen.findByText("Continue with Google");
    expect(screen.queryByText("fixture@example.invalid")).toBeNull();
  } finally {
    fetch.mockRestore();
  }
}, 20000);
