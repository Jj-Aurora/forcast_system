package com.jLu.dto;

// Implements: [REQ-07][REQ-16][AC-22][AC-43] tasks.md T099/T100 — plan.md#3.5 RatioValue 契约
// （numerator/denominator/value?/available）；零分母不可计算：available=false 且不给 value（AC-22）
public class RatioValue {

    private long numerator;
    private long denominator;
    private String value;
    private boolean available;

    public long getNumerator() { return numerator; }
    public void setNumerator(long numerator) { this.numerator = numerator; }

    public long getDenominator() { return denominator; }
    public void setDenominator(long denominator) { this.denominator = denominator; }

    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }

    public boolean getAvailable() { return available; }
    public void setAvailable(boolean available) { this.available = available; }
}
