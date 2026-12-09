# Interface polish, v0.1.5

The owner approved this direction for Android and Windows on December 9, 2026:

- **Product:** Invitation-only conversations, calls, and screen sharing between friends on phone and laptop.
- **Character:** Familiar, quiet, direct.
- **World:** A small circle of friends, with BroTalk's graphite surfaces and existing periwinkle accent.
- **Moments:** People's avatars and live video carry the color and visual attention.
- **Signature:** The existing speech bubble with two message lines, used consistently in branding and conversation contexts.

## Audit and scope

Both interfaces needed a polish pass. Existing flat branding, native typography, dark palette, navigation, section order, and features are retained. Neither platform used decorative gradients, glows, emoji navigation, or looping animations.

The audit found uneven spacing; too many similar text colors; faint small metadata; inconsistent icon sizing and weights; generic login copy; and inconsistent branding. Windows also had cramped fixed-height call video, unstyled microphone feedback, weak keyboard focus in the search/composer, and a misleading noninteractive header chevron. Android needed scrolling auth forms, better large-text handling, and a call palette consistent with the rest of the app.

## Nine passes

1. **Spacing:** Use a 4px/dp rhythm and consistent repeated rows, avatar alignment, and control padding. Preserve Android's 48dp minimum touch targets and larger call controls.
2. **Color:** Share graphite surfaces, periwinkle, three readable text roles, and restrained semantic colors. Correct button and metadata contrast.
3. **Icons:** Keep Lucide on Windows and native Material icons on Android, with consistent action sizes and meaningful accessibility labels.
4. **Copy:** Name the current task and explain existing account/invitation behavior plainly; remove generic greeting copy.
5. **Type:** Keep native Segoe UI and Android sans fonts, restrained 400/500/600 weights, readable metadata, and tabular timestamps.
6. **Layout:** Preserve screen order while improving form scrolling, small-window behavior, and call-control proportions.
7. **Details:** Use consistent radii, subtle borders, visible focus, and distinct selected/muted/pending/error states. Reuse the existing two-line speech bubble.
8. **Visuals:** Avatars and real call video provide the visual focus. No generated images, decorative scenes, or fabricated product claims were added.
9. **Motion:** Keep short feedback transitions and reduced-motion support; avoid new animated layout effects.

## Verification

Builds and tests run only in GitHub Actions. Windows rendering uses the real built frontend with isolated fixture data and simulated media. Such previews verify layout and accessible controls, not live-service integration or physical call quality. Android compile/lint checks cannot replace inspecting native layouts with a keyboard, large system text, and actual video on a phone. Final build, deployment, and release run IDs are recorded in the published release notes.

## Attribution

The design process follows **unslop by Damir Sokolovsky ([@heydamir](https://x.com/heydamir))**, licensed under CC BY 4.0. The approved application is a polish pass adapted to BroTalk's existing brand and native Android touch/accessibility requirements.
