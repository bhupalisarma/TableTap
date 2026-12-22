package com.tabletap.archfixture.good.catalog.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.tabletap.archfixture.good.catalog.api.MenuItemView;

@Entity
@Table(schema = "catalog", name = "menu_items")
public class MenuItemEntity {
    MenuItemView toView() {
        return new MenuItemView("dal", 12000);
    }
}
