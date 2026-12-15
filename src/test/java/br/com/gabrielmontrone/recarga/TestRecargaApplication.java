package br.com.gabrielmontrone.recarga;

import org.springframework.boot.SpringApplication;

public class TestRecargaApplication {

	public static void main(String[] args) {
		SpringApplication.from(RecargaApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
