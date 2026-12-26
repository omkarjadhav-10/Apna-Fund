export const googleClientId = process.env.EXPO_PUBLIC_GOOGLE_CLIENT_ID?.trim();

export async function googleToken() {
  if (!googleClientId) throw new Error("Google client ID required");
  const { GoogleSignin, isSuccessResponse } = require("@react-native-google-signin/google-signin") as
    typeof import("@react-native-google-signin/google-signin");
  GoogleSignin.configure({ webClientId: googleClientId });
  await GoogleSignin.hasPlayServices();
  const result = await GoogleSignin.signIn();
  if (!isSuccessResponse(result)) return null;
  if (!result.data.idToken) throw new Error("401");
  return result.data.idToken;
}
