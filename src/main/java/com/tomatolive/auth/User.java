package com.tomatolive.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User implements Persistable<UUID> {
    @Id
    private UUID id;
    @Enumerated(EnumType.STRING)
    private Role role;
    private String name;
    private Double lat;
    private Double lng;
    private int capacity = 2;
    @Column(name = "active_order_count")
    private int activeOrderCount;
    @Column(name = "created_at")
    private Instant createdAt;

    @Transient
    private boolean isNew;

    protected User() {}

    public User(Role role, String name, Double lat, Double lng, int capacity) {
        this.id = UUID.randomUUID();
        this.isNew = true;
        this.role = role;
        this.name = name;
        this.lat = lat;
        this.lng = lng;
        this.capacity = capacity;
        this.createdAt = Instant.now();
    }

    @PostLoad
    @PostPersist
    void markStored() { isNew = false; }

    @Override
    public boolean isNew() { return isNew; }

    @Override
    public UUID getId() { return id; }
    public Role getRole() { return role; }
    public Double getLat() { return lat; }
    public Double getLng() { return lng; }
    public int getCapacity() { return capacity; }
    public int getActiveOrderCount() { return activeOrderCount; }
}
