# Contributing to Cache Benchmark - Dicer Evaluation

Thank you for your interest in contributing! This project benchmarks caching strategies to demonstrate the benefits of Databricks' Dicer auto-sharder.

## How to Contribute

### Reporting Issues

- Check existing issues before creating a new one
- Use the issue template if available
- Include steps to reproduce, expected behavior, and actual behavior
- Include environment details (Java version, OS, Docker version)

### Pull Requests

1. Fork the repository
2. Create a feature branch (`git checkout -b feature/amazing-feature`)
3. Make your changes
4. Run tests (`mvn test`)
5. Commit your changes (`git commit -m 'Add amazing feature'`)
6. Push to your branch (`git push origin feature/amazing-feature`)
7. Open a Pull Request

### Development Setup

```bash
# Clone your fork
git clone https://github.com/YOUR_USERNAME/cache-benchmark-dicer.git
cd cache-benchmark-dicer

# Build
mvn clean package -DskipTests

# Run tests
mvn test

# Run locally
java -jar target/cache-benchmark.jar --help
```

### Code Style

- Follow standard Java conventions
- Use meaningful variable and method names
- Add Javadoc for public methods
- Keep methods focused and small

### Adding New Cache Strategies

1. Implement the `CacheStrategy` interface
2. Add the strategy to `BenchmarkRunner.java`
3. Update `BenchmarkServer.java` if HTTP API support is needed
4. Add tests in `src/test/java`
5. Update documentation

### Testing

- Write unit tests for new functionality
- Ensure all existing tests pass
- Test with both simulated and real infrastructure when applicable

## Code of Conduct

- Be respectful and inclusive
- Focus on constructive feedback
- Help others learn and grow

## Questions?

Open an issue with the "question" label or start a discussion.

Thank you for contributing!
