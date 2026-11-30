package com.longzhousz.ami;

import android.app.Instrumentation;
import android.os.Bundle;

public final class AssistantHarnessInstrumentation extends Instrumentation {
    private Bundle arguments;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        this.arguments = arguments == null ? new Bundle() : new Bundle(arguments);
        start();
    }

    @Override
    public void onStart() {
        AssistantHarnessComparison.run(this, arguments);
    }
}
