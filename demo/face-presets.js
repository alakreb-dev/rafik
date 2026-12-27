/* Three directions for the face, over the same state machine. */

export const PRESETS = {
  // Default: what his reference actually is. Two flat emissive eyes on true
  // black. No head, no plate, no brows, no mouth except while speaking. The
  // expressions live in the shape of the two lights.
  lights: {
    style: "eyes",
    bg: ["#000000", "#000000"],
    plate: null, plateGlow: 0, radius: 0, eyeScale: 1, eyeSpacing: 0.44,
    irisScale: 0, smile: false, tint: "#3fe3ff", cheek: false, brows: false,
    plateStroke: 0,
  },
  soft: {
    bg: ["#1a1410", "#0a0806"],
    plate: ["#3a2f26", "#241d17", "#171210"],
    plateGlow: 0.18, radius: 1.02, eyeScale: 0.62, eyeSpacing: 0.4,
    irisScale: 0.9, smile: true, tint: "#ffcf9a", cheek: true, brows: true,
    plateStroke: 0.18,
  },
  dots: {
    bg: ["#241a12", "#100b08"],
    plate: null, plateGlow: 0, radius: 0, eyeScale: 0.9, eyeSpacing: 0.42,
    irisScale: 1, smile: true, tint: "#ffe0b8", cheek: false, brows: false,
    plateStroke: 0,
  },
  character: {
    bg: ["#151b1a", "#080b0a"],
    plate: ["#26343a", "#182327", "#0e1518"],
    plateGlow: 0.22, radius: 0.92, eyeScale: 0.78, eyeSpacing: 0.44,
    irisScale: 1.05, smile: true, tint: "#a8f0d2", cheek: true, brows: true,
    plateStroke: 0.22,
  },
};
