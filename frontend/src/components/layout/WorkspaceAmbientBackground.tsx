/**
 * Dedicated luminous ambient backdrop for <AppShell /> (Shell B), recreating
 * the silky peach-orange studio glows over a clean warm cream canvas.
 */
export function WorkspaceAmbientBackground() {
  return (
    <div
      aria-hidden="true"
      className="pointer-events-none fixed inset-0 z-0 overflow-hidden bg-[#FAF5F0]"
    >
      {/* 1. Upper-Right Sweep: airy pale-peach glow behind Upgrade to Pro & Assistant */}
      <div
        className="absolute -top-[18%] -right-[8%] h-[72vh] w-[62vw] rounded-full blur-[90px]"
        style={{
          background:
            'radial-gradient(ellipse 68% 64% at 62% 36%, rgba(244, 170, 128, 0.46) 0%, rgba(249, 206, 178, 0.36) 44%, rgba(250, 245, 240, 0) 76%)',
        }}
      />

      {/* 2. Bottom-Left Sidebar Glow: luminous peach-to-orange bloom radiating under footer */}
      <div
        className="absolute -bottom-[14%] -left-[8%] h-[54vh] w-[42vw] rounded-full blur-[70px]"
        style={{
          background:
            'radial-gradient(circle at 26% 78%, rgba(222, 106, 53, 0.76) 0%, rgba(236, 132, 78, 0.62) 34%, rgba(248, 184, 146, 0.44) 58%, rgba(250, 245, 240, 0) 80%)',
        }}
      />

      {/* 3. Bottom-Right Bloom: deep silky peach curve behind Unlock Pro Features */}
      <div
        className="absolute -right-[6%] -bottom-[16%] h-[60vh] w-[52vw] rounded-full blur-[74px]"
        style={{
          background:
            'radial-gradient(circle at 76% 78%, rgba(222, 106, 53, 0.68) 0%, rgba(236, 132, 78, 0.52) 40%, rgba(248, 184, 146, 0.34) 64%, rgba(250, 245, 240, 0) 82%)',
        }}
      />

      {/* Luminous center cream veil keeping headline, composer & cards airy and legible */}
      <div
        className="absolute inset-0"
        style={{
          background:
            'radial-gradient(ellipse 58% 58% at 47% 43%, rgba(250, 245, 240, 0.88) 0%, rgba(250, 245, 240, 0.22) 72%, rgba(250, 245, 240, 0) 100%)',
        }}
      />
    </div>
  );
}
