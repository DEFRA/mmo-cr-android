module CrRelease
  # The app version in version.properties — the single place a person or an automated bump edits it.
  module Version
    PATH = File.join(ROOT, "version.properties").freeze
    NAME_PATTERN = /\A\d+(?:\.\d+)*\z/
    CODE_PATTERN = /\A[1-9]\d*\z/
    MAX_CODE = BUILD_WIDTH - 1
    MAX_REVISION = REVISION_WIDTH - 1
    REVISION_PATTERN = /\A(?:0|[1-9]\d?)\z/

    Value = Struct.new(:name, :code) do
      def tag
        "v#{name}-BUILD_#{code}"
      end
    end

    module_function

    def read(path = PATH)
      parse(File.read(path))
    rescue Errno::ENOENT
      CrRelease.fail!("#{File.basename(path)} not found")
    end

    # The versionCode uploaded to Play; N and R stay within their widths so codes never collide.
    def channel_code(build_number, channel, revision)
      unless build_number.between?(1, MAX_CODE) && revision.between?(0, MAX_REVISION)
        CrRelease.fail!("Build number #{build_number} or config revision #{revision} is out of range")
      end

      channel * CHANNEL_WIDTH + build_number * REVISION_WIDTH + revision
    end

    # The config revision the workflow resolved for this run; local runs default to 0, CI must set it.
    def revision!(value = ENV["CONFIG_REVISION"], required: ENV["GITHUB_ACTIONS"] == "true")
      text = value.to_s.strip
      CrRelease.fail!("CONFIG_REVISION is not set; the release workflow resolves it in the compile job") if text.empty? && required
      return 0 if text.empty?
      return text.to_i if text.match?(REVISION_PATTERN)

      CrRelease.fail!("Config revision '#{value}' must be a whole number from 0 to #{MAX_REVISION}")
    end

    def parse(text)
      values = text.each_line.filter_map do |line|
        line = line.strip
        next if line.empty? || line.start_with?("#")

        line.split("=", 2).map(&:strip)
      end.to_h
      name = values["VERSION_NAME"].to_s
      code = values["VERSION_CODE"].to_s
      CrRelease.fail!("VERSION_NAME '#{name}' must look like 1.2.3") unless name.match?(NAME_PATTERN)
      unless code.match?(CODE_PATTERN) && code.to_i <= MAX_CODE
        CrRelease.fail!("VERSION_CODE '#{code}' must be a whole number from 1 to #{MAX_CODE}")
      end

      Value.new(name, code.to_i)
    end
  end
end
