package com.zabaan.repository;

import com.zabaan.model.PartyAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PartyAccountRepository extends JpaRepository<PartyAccount, UUID> {

    List<PartyAccount> findByMerchantIdOrderByTotalPendingUdhaarDesc(UUID merchantId);

    Optional<PartyAccount> findByMerchantIdAndPartyNameIgnoreCase(UUID merchantId, String partyName);

    Optional<PartyAccount> findFirstByMerchantIdAndPartyNameContainingIgnoreCase(UUID merchantId, String partyName);
}
