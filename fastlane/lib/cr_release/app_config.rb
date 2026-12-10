require "json"
require "uri"

module CrRelease
  # Stage configuration: GitHub Environment variables CR_APP_CFG_<KEY>, allow-listed by config/app-config.schema.json,
  # packaged as the mmocr_app_config.json asset (ADR 0024).
  module AppConfig
    PREFIX = "CR_APP_CFG_".freeze
    SCHEMA_PATH = File.join(ROOT, "config", "app-config.schema.json").freeze
    TYPES = %w[url string bool].freeze
    SPEC_FIELDS = %w[type required log tracking description unusedWhen].freeze
    KEY_PATTERN = /\A[A-Z][A-Z0-9_]*\z/
    SECRET_WORDS = %w[SECRET PASSWORD TOKEN PRIVATE CREDENTIAL].freeze
    MAX_URL_LENGTH = 2048
    MAX_STRING_LENGTH = 512
    # Required only under real sign-in (USE_FAKE_SIGN_IN=false); a blank one would ship a broken build.
    REAL_SIGN_IN_KEYS = %w[MSAL_CLIENT_ID MSAL_API_SCOPE MSAL_AUTHORITY_URL].freeze

    class Config
      attr_reader :values, :unknown, :unused

      def initialize(schema, values, unknown, unused = {})
        @schema = schema
        @values = values
        @unknown = unknown
        @unused = unused
      end

      def loggable
        @values.to_h { |key, value| [key, @schema.fetch(key).fetch("log", true) ? value : "(not logged)"] }
      end

      def write!(path)
        File.write(path, JSON.generate(@values))
      end
    end

    module_function

    # The validated config of this job's GitHub Environment, from CR_APP_CFG_VARS = toJSON(vars).
    def from_env!(vars_json)
      config = resolve(load_schema, vars_json)
      config.unknown.each { |name| FastlaneCore::UI.important("Ignoring #{name}: not declared in config/app-config.schema.json") }
      config.unused.each { |name, flag| FastlaneCore::UI.message("Not packaging #{name}: #{flag} is true") }
      config.loggable.each { |key, value| FastlaneCore::UI.message("App config #{key}: #{value}") }
      config
    rescue Error => e
      CrRelease.fail!(e.message)
    end

    def load_schema(path = SCHEMA_PATH)
      build_schema(JSON.parse(File.read(path)))
    rescue JSON::ParserError, Errno::ENOENT => e
      raise Error, "Cannot read #{File.basename(path)}: #{e.class}"
    end

    def build_schema(raw)
      keys = raw.is_a?(Hash) ? raw["keys"] : nil
      raise Error, "App config schema must have a \"keys\" object" unless keys.is_a?(Hash)

      errors = keys.flat_map { |name, spec| spec_errors(name, spec) }
      errors += keys.filter_map { |name, spec| unused_when_error(name, spec, keys) }
      raise Error, "Invalid app config schema: #{errors.join('; ')}" unless errors.empty?

      keys
    end

    def spec_errors(name, spec)
      return ["#{name}: must be an object"] unless spec.is_a?(Hash)

      errors = []
      errors << "#{name}: must match #{KEY_PATTERN.source}" unless name.match?(KEY_PATTERN)
      if (word = SECRET_WORDS.find { |w| name.include?(w) })
        errors << "#{name}: contains #{word}; secrets must never be packaged in the app"
      end
      errors << "#{name}: unknown fields #{(spec.keys - SPEC_FIELDS).join(', ')}" unless (spec.keys - SPEC_FIELDS).empty?
      errors << "#{name}: type must be one of #{TYPES.join(', ')}" unless TYPES.include?(spec["type"])
      errors << "#{name}: required must be true or false" unless [true, false].include?(spec["required"])
      errors << "#{name}: log must be true or false" unless [nil, true, false].include?(spec["log"])
      errors << "#{name}: tracking must be true or false" unless [nil, true, false].include?(spec["tracking"])
      errors << "#{name}: tracking domains belong in the Data safety form, not stage config" if spec["tracking"] == true
      errors << "#{name}: description is required" if spec["description"].to_s.strip.empty?
      errors
    end

    def unused_when_error(name, spec, keys)
      flag = spec.is_a?(Hash) ? spec["unusedWhen"] : nil
      return nil if flag.nil?
      return "#{name}: unusedWhen must name a bool key" unless keys.dig(flag, "type") == "bool"
      return "#{name}: a required key cannot be unusedWhen" if spec["required"]

      nil
    end

    # vars_json is toJSON(vars): every variable visible to the job. Error messages never include values.
    def resolve(schema, vars_json)
      vars = JSON.parse(vars_json.to_s.strip.empty? ? "{}" : vars_json)
      raise Error, "CR_APP_CFG_VARS must be a JSON object" unless vars.is_a?(Hash)

      candidates = vars.select { |name, _| name.start_with?(PREFIX) }.transform_keys { |name| name.delete_prefix(PREFIX) }
      values = {}
      errors = []
      unused = {}
      schema.each do |key, spec|
        raw = candidates[key].to_s.strip
        flag = spec["unusedWhen"]
        if flag && candidates[flag].to_s.strip == "true"
          unused[PREFIX + key] = PREFIX + flag unless raw.empty?
          next
        end
        if raw.empty?
          real_sign_in = candidates["USE_FAKE_SIGN_IN"].to_s.strip == "false" && REAL_SIGN_IN_KEYS.include?(key)
          errors << "#{PREFIX}#{key} is required; set it as a variable on this GitHub Environment" if spec["required"] || real_sign_in
          next
        end
        value, error = parse_value(spec["type"], raw)
        if error
          errors << "#{PREFIX}#{key} #{error}"
        else
          values[key] = value
        end
      end
      raise Error, errors.join("; ") unless errors.empty?

      Config.new(schema, values, (candidates.keys - schema.keys).sort.map { |key| PREFIX + key }, unused)
    rescue JSON::ParserError
      raise Error, "CR_APP_CFG_VARS is not valid JSON"
    end

    def parse_value(type, raw)
      case type
      when "url" then parse_url(raw)
      when "bool" then %w[true false].include?(raw) ? [raw == "true", nil] : [nil, "must be true or false"]
      else
        return [nil, "must be a single line"] if raw.match?(/[\r\n]/)
        return [nil, "must be at most #{MAX_STRING_LENGTH} characters"] if raw.length > MAX_STRING_LENGTH

        [raw, nil]
      end
    end

    def parse_url(raw)
      return [nil, "must be at most #{MAX_URL_LENGTH} characters"] if raw.length > MAX_URL_LENGTH

      uri = URI.parse(raw)
      return [nil, "must be an https:// URL with a host"] unless uri.is_a?(URI::HTTPS) && !uri.host.to_s.empty?
      return [nil, "must not contain a user name or password"] if uri.userinfo

      [raw, nil]
    rescue URI::InvalidURIError
      [nil, "is not a valid URL"]
    end
  end
end
