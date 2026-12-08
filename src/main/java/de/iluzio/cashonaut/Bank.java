package de.iluzio.cashonaut;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

interface Bank extends AutoCloseable {
    List<Account> accounts();
    Fetch fetch(Account account);
    @Override void close();

    interface Factory {
        Bank open(Login login, String pin, Function<String,String> tan,
                  Function<Map<String,String>,String> method);
    }
}
