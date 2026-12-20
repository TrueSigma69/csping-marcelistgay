package de.csping;

public final class Marker {
    public final String id;
    public final String ownerName;
    public final String ownerId;
    public final String dim;
    public final double x, y, z;
    public final boolean local;
    public long createdMs;
    public long durationMs;
    public boolean alarm;

    public Marker(String id, String ownerName, String ownerId, String dim,
                  double x, double y, double z, long createdMs, long durationMs,
                  boolean alarm, boolean local) {
        this.id = id;
        this.ownerName = ownerName;
        this.ownerId = ownerId;
        this.dim = dim;
        this.x = x;
        this.y = y;
        this.z = z;
        this.createdMs = createdMs;
        this.durationMs = durationMs;
        this.alarm = alarm;
        this.local = local;
    }

    public long expiresAt() {
        return createdMs + durationMs;
    }
}
