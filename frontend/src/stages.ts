export const stages = [
  "CLONING",
  "BUILDING",
  "DEPLOYING",
  "HEALTH_CHECKING",
  "LIVE",
];
export const indexOf = (s: string) =>
  stages.indexOf(
    s === "IMAGE_READY" ? "BUILDING" : s === "ROUTING" ? "HEALTH_CHECKING" : s,
  );
