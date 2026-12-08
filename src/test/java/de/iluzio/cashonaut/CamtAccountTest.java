package de.iluzio.cashonaut;

import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.kapott.hbci.callback.HBCICallbackConsole;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.structures.Konto;
import static org.junit.jupiter.api.Assertions.*;

class CamtAccountTest {
    @Test void missingBicIsResolvedFromTheAccountsGermanIban() {
        HBCIUtils.init(new Properties(), new HBCICallbackConsole());
        try {
            var account = new Konto();
            account.iban = "DE77100500000000000123";
            EasyFinBank.prepareCamtAccount(account);
            assertEquals("BELADEBEXXX", account.bic);
        } finally {
            HBCIUtils.doneThread();
        }
    }

    @Test void bankSuppliedBicTakesPrecedence() {
        var account = new Konto();
        account.iban = "DE77100500000000000123";
        account.bic = "BELADEBE";
        EasyFinBank.prepareCamtAccount(account);
        assertEquals("BELADEBE", account.bic);
    }

    @Test void missingIbanAndUnresolvableBicIdentifyTheMissingField() {
        var account = new Konto("10050000", "123");
        assertTrue(assertThrows(IllegalStateException.class,
                () -> EasyFinBank.prepareCamtAccount(account)).getMessage().contains("IBAN"));
        for (String iban : new String[]{"AT611904300234573201", "DE00100500000000000123"}) {
            account.iban = iban;
            assertTrue(assertThrows(IllegalStateException.class,
                    () -> EasyFinBank.prepareCamtAccount(account)).getMessage().contains("BIC"));
            assertNull(account.bic);
        }
    }
}
