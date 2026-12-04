package com.jLu.dto;

// Implements: [REQ-17][AC-22][INV-13] tasks.md T102/T103 — plan.md#3.5 ComparisonValue 契约
// （current/baseline?/rate?/comparisonAvailable）；零基期 comparisonAvailable=false 且不给 rate（AC-22）
public class ComparisonValue {

    private String current;
    private String baseline;
    private String rate;
    private boolean comparisonAvailable;

    public String getCurrent() { return current; }
    public void setCurrent(String current) { this.current = current; }

    public String getBaseline() { return baseline; }
    public void setBaseline(String baseline) { this.baseline = baseline; }

    public String getRate() { return rate; }
    public void setRate(String rate) { this.rate = rate; }

    public boolean getComparisonAvailable() { return comparisonAvailable; }
    public void setComparisonAvailable(boolean comparisonAvailable) { this.comparisonAvailable = comparisonAvailable; }
}
