package com.qrpublic.apartment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;
import java.util.List;

@Entity
@Table(name = "request")
@Getter
@Setter
@NoArgsConstructor
public class Request {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long reqId;

    private String sellerName;

    private String description;

    @Column(updatable = false, insertable = false)
    private Timestamp createdAt;

    @OneToOne(cascade = CascadeType.DETACH)
    @JoinColumn(name = "created_by")
    private User createdBy;

    /**
     * Username of the authenticated caller that generated this request, taken from
     * the gateway-forwarded X-User-ID: the admin who created the link for a seller,
     * or the seller themselves on the self-service path.
     * <p>
     * Kept apart from {@link #createdBy} because that one is a foreign key to the
     * business {@code user} row, and admin accounts deliberately have no such row -
     * so an audit value cannot live there. Null on every request created before
     * changeset 043.
     */
    @Column(name = "created_by_username", length = 50)
    private String createdByUsername;

    private boolean authenticated;

    @OneToMany(mappedBy = "request", cascade = { CascadeType.PERSIST, CascadeType.MERGE, CascadeType.REMOVE })
    private List<Product> products;

    @OneToMany(mappedBy = "request", cascade = { CascadeType.PERSIST, CascadeType.MERGE })
    private List<Pricing> pricings;

    @OneToMany(mappedBy = "request", cascade = { CascadeType.REMOVE })
    private List<SaleEnvironment> saleEnvironments;

    @Column(name = "req_uuid", unique = true, nullable = false)
    private String reqUUID;

    private String reqAuthLink;

    private Timestamp startTime;

    private Timestamp endTime;

    /**
     * Who created this request, for display: the recorded caller username when
     * changeset 043 or later wrote one, otherwise the legacy {@code created_by}
     * foreign key's display name, otherwise null. Null is honest - it means the
     * creator was never captured, and callers render it as an em dash rather than
     * substituting a name.
     */
    public String resolveCreatorName() {
        if (createdByUsername != null && !createdByUsername.isBlank()) {
            return createdByUsername;
        }
        return createdBy != null ? createdBy.getName() : null;
    }
}
