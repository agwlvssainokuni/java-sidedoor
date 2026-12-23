package cherry.sidedoor.cli;

import java.util.concurrent.Callable;

import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** 各コマンドの共通部分。共通オプションは根のコマンドが持つ。 */
abstract class BaseCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    SidedoorCli root() {
        return (SidedoorCli) spec.root().userObject();
    }

    Settings settings() {
        try {
            return root().settings();
        } catch (IllegalArgumentException e) {
            throw new ParameterException(spec.commandLine(), e.getMessage());
        }
    }
}
