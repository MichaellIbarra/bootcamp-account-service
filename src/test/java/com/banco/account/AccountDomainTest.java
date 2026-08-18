package com.banco.account;

import com.banco.account.domain.account.model.Account;
import com.banco.account.domain.account.model.AccountRules;
import com.banco.account.domain.account.model.AccountStatus;
import com.banco.account.domain.account.model.AccountType;
import com.banco.account.domain.account.model.CustomerProfile;
import com.banco.account.domain.account.model.CustomerType;
import com.banco.account.domain.shared.Money;
import com.banco.account.domain.shared.PageResult;
import com.banco.account.domain.transaction.model.CommissionCalculator;
import com.banco.account.domain.transaction.model.Transaction;
import com.banco.account.domain.transaction.model.TransactionStatus;
import com.banco.account.domain.transaction.model.TransactionType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AccountDomainTest {

    @Test
    void money_normalizaEscalaYOperaciones() {
        assertThat(Money.of(new BigDecimal("1.235")).amount()).isEqualByComparingTo("1.24");
        assertThat(Money.of(null)).isEqualTo(Money.ZERO);
        assertThat(Money.add(Money.of(new BigDecimal("1.00")), Money.of(new BigDecimal("2.00")))
                .amount()).isEqualByComparingTo("3.00");
        assertThat(Money.subtract(Money.of(new BigDecimal("3.00")), Money.of(new BigDecimal("1.00")))
                .amount()).isEqualByComparingTo("2.00");
        assertThat(Money.isPositive(Money.of(new BigDecimal("0.01")))).isTrue();
    }

    @Test
    void account_aplicaDefaultsYVariantesInmutables() {
        Account account = new Account("a", "n", "c", CustomerType.PERSONAL, CustomerProfile.STANDARD,
                AccountType.AHORRO, "PEN", new BigDecimal("1.235"), Instant.EPOCH, AccountStatus.ACTIVE,
                null, 20, null, null, null, null, null, null);

        assertThat(account.balance()).isEqualByComparingTo("1.24");
        assertThat(account.maintenanceFee()).isEqualByComparingTo("0.00");
        assertThat(account.monthlyMovementCount()).isZero();
        assertThat(account.holders()).isEmpty();
        assertThat(account.freeMovementsRemaining()).isZero();
        assertThat(account.withBalance(new BigDecimal("10"), 2, "2026-08").balance())
                .isEqualByComparingTo("10.00");
        assertThat(account.withStatus(AccountStatus.CLOSED).status()).isEqualTo(AccountStatus.CLOSED);
    }

    @Test
    void transaction_yPageResult_aplicanValoresPorDefecto() {
        Transaction transaction = new Transaction("t", "a", "c", TransactionType.DEPOSITO,
                new BigDecimal("1.236"), "PEN", null, "d", null, "s", null, Instant.EPOCH, "k", null);
        assertThat(transaction.amount()).isEqualByComparingTo("1.24");
        assertThat(transaction.balanceAfter()).isEqualByComparingTo("0.00");
        assertThat(transaction.status()).isEqualTo(TransactionStatus.COMPLETED);

        PageResult<String> page = new PageResult<>(List.of("a"), 1, 2, 5);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(new PageResult<String>(null, 0, 0, 0).content()).isEmpty();
    }

    @Test
    void RN_26_movimientoEsInmutableYLaCorreccionEsUnNuevoMovimiento() {
        Transaction original = new Transaction("tx-original", "a", "c", TransactionType.DEPOSITO,
                new BigDecimal("10.00"), "PEN", new BigDecimal("110.00"), "deposit", null,
                "account-service", null, Instant.EPOCH, "idem-original", TransactionStatus.COMPLETED);
        Transaction correction = new Transaction("tx-reversal", "a", "c", TransactionType.RETIRO,
                new BigDecimal("10.00"), "PEN", new BigDecimal("100.00"), "reversal", original.id(),
                "account-service", null, Instant.EPOCH, "idem-reversal", TransactionStatus.COMPLETED);

        assertThat(Transaction.class.isRecord()).isTrue();
        assertThat(original.amount()).isEqualByComparingTo("10.00");
        assertThat(original.balanceAfter()).isEqualByComparingTo("110.00");
        assertThat(correction.relatedTransactionId()).isEqualTo(original.id());
        assertThat(correction.id()).isNotEqualTo(original.id());
    }

    @Test
    void accountRulesYComisiones_respetanCatalogo() {
        AccountRules rules = AccountRules.defaultRules();
        assertThat(rules.personalMaxByType()).containsEntry("AHORRO", 2);
        assertThat(rules.minInitialDeposit().get("PLAZO_FIJO")).isEqualByComparingTo("100.00");

        Account account = new Account("a", "n", "c", CustomerType.PERSONAL, CustomerProfile.STANDARD,
                AccountType.AHORRO, "PEN", BigDecimal.ZERO, Instant.EPOCH, AccountStatus.ACTIVE,
                BigDecimal.ZERO, 20, 3, null, 0, null, List.of(), List.of());
        assertThat(CommissionCalculator.shouldCharge(account, 3)).isTrue();
        assertThat(CommissionCalculator.shouldCharge(account, 2)).isFalse();
        assertThat(CommissionCalculator.calculateCommission(account, null)).isEqualByComparingTo("0");
    }
}
