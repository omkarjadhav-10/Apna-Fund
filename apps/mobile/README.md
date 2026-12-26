# Apna Fund Android development build

Use JDK 21, Node 22 and the Android SDK. Follow the root local setup through M3 first, including .local/gateway.pem. The debug config plugin copies only that public certificate into Android resources. Rerun prebuild and rebuild when it changes or when native dependencies change. Builds from M4 need a rebuild for Expo Crypto, Expo Network and React Native SVG. See the [two-session demo](../../docs/LOCAL_SETUP.md#member-and-reviewer) for the opt-in local integration test.

From apps/mobile run the following in PowerShell with an Android emulator running.

```powershell
npm.cmd ci
npm.cmd run typecheck
node --experimental-strip-types --test test/*.mjs src/features/payments/*.test.mjs
.\node_modules\.bin\jest.cmd --preset jest-expo --runInBand
npx.cmd expo prebuild --platform android --no-install
adb reverse tcp:8081 tcp:8081
npx.cmd expo run:android --no-bundler
npm.cmd start -- --localhost
```

Open the local Metro URL from the development client. The emulator reaches the HTTPS gateway at 10.0.2.2:8080. Only debug builds expose the Member, Admin and Outsider fixtures. Select Member to see Demo Fund. Sign out, reopen and verify the sign-in screen. Select Outsider to verify the empty state. Sign out while offline clears the local refresh token but cannot revoke it on the server until connectivity is available.

## Fund navigation

Select a fund to open Home. Android Back and Switch fund invalidate the selected client, clear the dashboard and reload authorized memberships. The O1 seed intentionally supplies just one fund. Run the T19 two-fund isolation test with `node --experimental-strip-types --test test/funds.mjs`.

Start Financial with the O4 local Compose overlay described in services/financial-service/README.md before opening Home. Feature screens accept FundScreenProps from src/features/funds/client.ts. Each client is bound to a single authenticated fund. Use dashboard(), payments(), ledger(), submit(body, key) and confirm(paymentId, key). Reuse the original key after an uncertain response. Create another client only by selecting a fund through the shell.
