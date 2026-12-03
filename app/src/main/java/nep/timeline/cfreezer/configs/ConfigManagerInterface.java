package nep.timeline.cfreezer.configs;

public interface ConfigManagerInterface {
    void readConfigWithBinder();

    void saveConfigWithBinder(boolean refresh);
}
