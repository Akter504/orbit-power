# How Orbit uses AI

[Русский](AI_USAGE.md) · **English**

[Akter504](https://github.com/Akter504) created Orbit, defined its goals, chose the first power bank to support and tested the prototype on an Android phone with a UGREEN PB610. The creator plans features, develops the app, reviews changes and decides what to release.

## Prototype development

For versions 0.1.0–0.1.2, ChatGPT and OpenAI Codex helped interpret Bluetooth messages using material provided by the creator. AI generated a substantial part of the prototype, including BLE connectivity, packet decoding, the UI, local history, build scripts and tests. The creator supplied captures, compared readings with the actual hardware and confirmed that port 2 represents the built-in cable.

The first three versions were reconstructed from source archives saved on December 27, 2026. December 25, 26 and 27 represent the reconstructed milestones for 0.1.0, 0.1.1 and 0.1.2 respectively. These dates do not establish when the original work occurred.

## Ongoing development

The creator writes the code and makes project decisions. AI helps reproduce bugs, write and run tests, review changes and maintain documentation. AI changes to application code require a specific request from the creator. This document should reflect any substantial changes in those roles.

Orbit has no runtime AI service. It does not send power bank readings or logs to ChatGPT. Anything shared manually in a chat or issue is visible to the recipient. Remove Bluetooth addresses, personal labels, serial numbers and secrets before sharing. Signing keys stay with the build owner.

## Release review checklist

- Check changes against the intended task. Inspect permissions in the built APK and review what reaches history, diagnostics and the clipboard.
- Run the decoder tests and simulated BLE tests. Document physical device and phone combinations separately.
- For Bluetooth changes, check backgrounding, returning from the permission dialog, manual disconnect and reopening the app.
- Compare power use on the same phone with matched brightness, duration, workload and temperature. Measure foreground and background separately before reporting battery impact.

See the [README](README.en.md) for privacy details and test instructions.

For the combined 0.1.2 release the creator asked Codex to anonymize the repository, replace the recordings with synthetic fixtures and mask identifiers in the app. Codex implemented and tested these changes.
