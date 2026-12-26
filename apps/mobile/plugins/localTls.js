const { withDangerousMod } = require("expo/config-plugins");
const fs = require("node:fs");
const path = require("node:path");

// Only the debug build trusts the development gateway certificate.
module.exports = config => withDangerousMod(config, ["android", async config => {
  const { platformProjectRoot, projectRoot } = config.modRequest;
  const debug = path.join(platformProjectRoot, "app/src/debug");
  const certificate = path.resolve(projectRoot, "../../.local/gateway.pem");
  for (const directory of ["raw", "xml"]) {
    fs.mkdirSync(path.join(debug, "res", directory), { recursive: true });
  }
  fs.copyFileSync(certificate, path.join(debug, "res/raw/apna_gateway.pem"));
  fs.writeFileSync(path.join(debug, "res/xml/apna_network.xml"), `
<network-security-config>
  <domain-config cleartextTrafficPermitted="true">
    <domain>localhost</domain>
    <domain>127.0.0.1</domain>
  </domain-config>
  <domain-config>
    <domain>10.0.2.2</domain>
    <trust-anchors><certificates src="@raw/apna_gateway"/></trust-anchors>
  </domain-config>
</network-security-config>`);
  const manifest = path.join(debug, "AndroidManifest.xml");
  const xml = fs.readFileSync(manifest, "utf8");
  if (!xml.includes("android:networkSecurityConfig")) {
    fs.writeFileSync(manifest, xml.replace("<application", '<application android:networkSecurityConfig="@xml/apna_network"'));
  }
  return config;
}]);
