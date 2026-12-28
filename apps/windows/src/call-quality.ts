export type CallQuality = { ping: number; rating: "Good" | "Fair" | "Poor"; relay: boolean };

// Use the selected route. Other successful ICE candidate pairs can stay in
// the report after a network change, even though they no longer carry media.
export function callQuality(report: RTCStatsReport, relay: boolean): CallQuality | undefined {
  let selected: string | undefined;
  let nominated: number | undefined;
  let feedback: number | undefined;
  let loss = 0;
  const validRtt = (value: unknown): value is number =>
    typeof value === "number" && Number.isFinite(value) && value >= 0;
  report.forEach((row) => {
    if (row.type === "transport" && row.selectedCandidatePairId) selected = row.selectedCandidatePairId;
    if (row.type === "candidate-pair" && row.nominated && row.state === "succeeded" &&
      validRtt(row.currentRoundTripTime)) nominated = row.currentRoundTripTime;
    if (row.type === "remote-inbound-rtp" && (row.kind ?? row.mediaType) === "audio") {
      if (validRtt(row.roundTripTime)) feedback = row.roundTripTime;
      if (Number.isFinite(row.fractionLost) && row.fractionLost >= 0 && row.fractionLost <= 1)
        loss = Math.max(loss, row.fractionLost);
    }
  });
  const active = selected ? report.get(selected)?.currentRoundTripTime : nominated;
  const seconds = validRtt(active) ? active : feedback;
  if (!validRtt(seconds)) return;
  const ping = Math.round(seconds * 1000);
  const rating = ping > 300 || loss >= .05 ? "Poor" : ping > 150 || loss >= .02 ? "Fair" : "Good";
  return { ping, rating, relay };
}
