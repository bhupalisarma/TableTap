package com.tabletap.archfixture.bad.ordering.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Violation: an ordering entity mapped into catalog's schema. */
@Entity
@Table(schema = "catalog", name = "orders")
public class OrderEntity {
}
