export const invitations = {
  brand: "Apna Fund", invite: "Invite member", accept: "Accept invitation", join: "Join fund",
  email: "Google account email", code: "Invitation code",
  generate: "Create invitation code", working: "Please wait…", again: "Try again",
  issueHint: "Only the person signed in with this email can use the code.",
  joinHint: "Sign in with the invited Google account and paste the code your Admin shared.",
  invalidEmail: "Enter a valid Google account email.", invalidCode: "Paste the full invitation code.",
  ready: "Invitation ready", joined: "Invitation accepted", expires: "Expires",
  private: "Share this code privately with the invitee. It can be used once. Save it before closing this screen.",
  share: "Share code", shareFailed: "Select and copy the code to share it manually.",
  pending: "Catch-up due", pendingHint: "Your membership becomes active after the catch-up contribution is paid in full.",
  done: "Done", cancel: "Cancel", offline: "Connect to the internet to continue.",
  retry: "We couldn’t verify the result. Try again with the same details.",
  failures: {
    "401": "Sign in again to continue.", "403": "Only the fund Admin can invite members.",
    "404": "Invitation unavailable. Check the code and your signed-in account.",
    "409": "This invitation or membership already exists. Check My Funds.",
    "422": "Check the email and try again.", "429": "Too many attempts. Try again in a minute.",
  },
};

export const offline = {
  title: "Offline members", name: "Member name", add: "Add offline member", added: "Added",
  hint: "Add someone who doesn’t use the app. They can link a Google account later without losing their records.",
  empty: "No offline members yet.", linked: "Account linked", link: "Link account",
  linkHint: "Enter their verified Google email. A new code replaces any previous code for this member.",
  active: "Active", activeHint: "You can now open your fund from My Funds.",
  invalid: "Enter a name of up to 100 characters.", conflict: "Check the member list before trying again.",
  denied: "Reopen My Funds and check your access.",
};
