package com.anpr.model;

/**
 * Plate data read from one camera push (Java port of Python's extract_plate_info()).
 */
public class PlateInfo {

    /** Cleaned plate (A-Z, 0-9 only), or null when the camera could not read it ("noplate") */
    private final String plateNumber;

    /** 0.0 – 1.0 (the camera's 81 becomes 0.81) */
    private final double confidenceScore;

    /** yyyy-MM-ddTHH:mm:ss — camera SnapTime, or server time if the camera sent none */
    private final String pictureTime;

    public PlateInfo(String plateNumber, double confidenceScore, String pictureTime) {
        this.plateNumber = plateNumber;
        this.confidenceScore = confidenceScore;
        this.pictureTime = pictureTime;
    }

    public String getPlateNumber() { return plateNumber; }
    public double getConfidenceScore() { return confidenceScore; }
    public String getPictureTime() { return pictureTime; }

    public boolean hasPlate() { return plateNumber != null; }

    @Override
    public String toString() {
        return "PlateInfo{plate=" + plateNumber + ", conf=" + confidenceScore + ", time=" + pictureTime + "}";
    }
}
