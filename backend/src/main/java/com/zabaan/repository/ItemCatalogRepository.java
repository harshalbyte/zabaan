package com.zabaan.repository;

import com.zabaan.model.ItemCatalog;
import com.zabaan.model.enums.MerchantRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ItemCatalogRepository extends JpaRepository<ItemCatalog, UUID> {

    List<ItemCatalog> findByRole(MerchantRole role);

    Optional<ItemCatalog> findFirstByRoleAndItemNameIgnoreCase(MerchantRole role, String itemName);
}
